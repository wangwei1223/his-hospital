package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.Price;
import com.his.catalog.PriceService;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.pharmacy.PharmacyAccess;
import com.his.pharmacy.StockService;
import com.his.store.StoreEntities.Check;
import com.his.store.StoreEntities.PriceAdj;
import com.his.store.StoreEntities.PriceAdjItem;
import com.his.store.StoreItems.Item;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 调价损益：药品 / 耗材的新零售价生效后（定时任务每分钟检查最近 3 天内生效的价格），按生效时各库房、各药房的结存计算
 * 损益 =（新价 − 原价）× 结存，每条新价格只算一次。没有原价（首次定价）或价格未变的不计。
 */
@Service
public class StorePriceAdjService {
    private static final Logger log = LoggerFactory.getLogger(StorePriceAdjService.class);
    private final StoreMappers.PriceAdjMapper adjs;
    private final StoreMappers.PriceAdjItemMapper adjItems;
    private final StoreMappers.StatMapper stat;
    private final PriceService prices;
    private final StoreItems items;
    private final StockService pharmacyStock;
    private final StoreAccess access;
    private final PharmacyAccess pharmacies;
    private final TransactionTemplate tx;

    public StorePriceAdjService(StoreMappers.PriceAdjMapper adjs, StoreMappers.PriceAdjItemMapper adjItems, StoreMappers.StatMapper stat, PriceService prices,
                                StoreItems items, StockService pharmacyStock, StoreAccess access, PharmacyAccess pharmacies, PlatformTransactionManager tm) {
        this.adjs = adjs; this.adjItems = adjItems; this.stat = stat; this.prices = prices; this.items = items; this.pharmacyStock = pharmacyStock;
        this.access = access; this.pharmacies = pharmacies; this.tx = new TransactionTemplate(tm);
    }

    @Scheduled(initialDelay = 75_000, fixedDelay = 60_000)
    public void run() {
        try { process(LocalDateTime.now()); }
        catch (RuntimeException e) { log.warn("调价损益计算失败：{}", e.getMessage()); }
    }

    /** 计算尚未计算的已生效新价格，返回新增条数。 */
    public int process(LocalDateTime now) {
        List<Price> list = prices.effectiveBetween(List.of(StoreEntities.DRUG, StoreEntities.MATERIAL), now.minusDays(3), now);
        if (list.isEmpty()) return 0;
        Set<Long> done = new HashSet<>();
        adjs.selectList(new LambdaQueryWrapper<PriceAdj>().in(PriceAdj::getPriceId, list.stream().map(Price::getId).toList()))
                .forEach(a -> done.add(a.getPriceId()));
        int n = 0;
        for (Price p : list) {
            if (done.contains(p.getId())) continue;
            try {
                Boolean made = tx.execute(s -> handle(p));
                if (Boolean.TRUE.equals(made)) n++;
            } catch (DuplicateKeyException e) {
                // 另一实例已算过
            } catch (RuntimeException e) {
                log.warn("调价损益计算失败 {} {}：{}", p.getItemType(), p.getItemCode(), e.getMessage());
            }
        }
        return n;
    }

    private boolean handle(Price p) {
        Price old = prices.priceAt(p.getItemType(), p.getItemCode(), p.getEffectiveFrom().minusSeconds(1));
        if (old == null || old.getId().equals(p.getId()) || old.getUnitPrice() == null || p.getUnitPrice() == null) return false;
        BigDecimal diff = p.getUnitPrice().subtract(old.getUnitPrice());
        if (diff.signum() == 0) return false;
        Map<String, BigDecimal> rows = new LinkedHashMap<>();   // "STORE|id" / "PHARMACY|id" → qty
        for (Map<String, Object> m : stat.qtyByStore(p.getItemType(), p.getItemCode()))
            rows.put(Check.STORE + "|" + m.get("dept"), StorePlanService.num(m.get("qty")));
        if (StoreEntities.DRUG.equals(p.getItemType()))
            pharmacyStock.qtyByPharmacy(p.getItemCode()).forEach((id, q) -> rows.put(Check.PHARMACY + "|" + id, q));
        BigDecimal total = rows.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        Item it = items.map(p.getItemType(), List.of(p.getItemCode())).get(p.getItemCode());
        PriceAdj a = new PriceAdj();
        a.setPriceId(p.getId());
        a.setItemKind(p.getItemType());
        a.setItemCode(p.getItemCode());
        a.setItemName(it == null ? p.getItemCode() : it.name());
        a.setSpec(it == null ? null : it.spec());
        a.setUnit(it == null ? null : it.unit());
        a.setOldPrice(old.getUnitPrice());
        a.setNewPrice(p.getUnitPrice());
        a.setEffectiveAt(p.getEffectiveFrom());
        a.setTotalQty(total);
        a.setAmount(total.multiply(diff).setScale(2, RoundingMode.HALF_UP));
        adjs.insert(a);
        for (var e : rows.entrySet()) {
            String[] k = e.getKey().split("\\|");
            PriceAdjItem r = new PriceAdjItem();
            r.setAdjId(a.getId());
            r.setDeptKind(k[0]);
            r.setDeptId(Long.valueOf(k[1]));
            r.setQty(e.getValue());
            r.setAmount(e.getValue().multiply(diff).setScale(2, RoundingMode.HALF_UP));
            adjItems.insert(r);
        }
        return true;
    }

    // ---------------------------------------------------------------- 查询

    public record DeptVO(String deptKind, Long deptId, String deptName, BigDecimal qty, BigDecimal amount) {}
    public record AdjVO(Long id, String itemKind, String itemCode, String itemName, String itemNameEn, String spec, String unit, BigDecimal oldPrice,
                        BigDecimal newPrice, LocalDateTime effectiveAt, BigDecimal totalQty, BigDecimal amount, List<DeptVO> depts) {}
    /** gain 增值合计、loss 减值合计（正数）。 */
    public record AdjPage(PageResult<AdjVO> page, BigDecimal gain, BigDecimal loss) {}

    public AdjPage page(PageQuery q, String kind, String keyword, LocalDate from, LocalDate to) {
        if (from != null && to != null) StoreReportService.checkPeriod(from, to);
        String k = keyword == null ? null : keyword.trim();
        java.util.function.Supplier<LambdaQueryWrapper<PriceAdj>> mk = () -> new LambdaQueryWrapper<PriceAdj>()
                .eq(kind != null && !kind.isBlank(), PriceAdj::getItemKind, kind)
                .ge(from != null, PriceAdj::getEffectiveAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, PriceAdj::getEffectiveAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .and(k != null && !k.isEmpty(), x -> x.likeRight(PriceAdj::getItemCode, k).or().like(PriceAdj::getItemName, k));
        var w = mk.get().orderByDesc(PriceAdj::getEffectiveAt).orderByDesc(PriceAdj::getId);
        BigDecimal gain = BigDecimal.ZERO, loss = BigDecimal.ZERO;
        for (PriceAdj a : adjs.selectList(mk.get().select(PriceAdj::getAmount))) {
            if (a.getAmount().signum() > 0) gain = gain.add(a.getAmount()); else loss = loss.add(a.getAmount().negate());
        }
        var page = adjs.selectPage(q.toPage(), w);
        List<Long> ids = page.getRecords().stream().map(PriceAdj::getId).toList();
        Map<Long, List<PriceAdjItem>> byAdj = new HashMap<>();
        if (!ids.isEmpty()) adjItems.selectList(new LambdaQueryWrapper<PriceAdjItem>().in(PriceAdjItem::getAdjId, ids).orderByAsc(PriceAdjItem::getDeptKind)
                .orderByAsc(PriceAdjItem::getDeptId)).forEach(r -> byAdj.computeIfAbsent(r.getAdjId(), x -> new ArrayList<>()).add(r));
        Map<String, Map<String, Item>> names = new HashMap<>();
        page.getRecords().stream().map(PriceAdj::getItemKind).distinct().forEach(kd -> names.put(kd, items.map(kd,
                page.getRecords().stream().filter(a -> a.getItemKind().equals(kd)).map(PriceAdj::getItemCode).distinct().toList())));
        boolean en = "en".equals(LocaleContextHolder.getLocale().getLanguage());
        return new AdjPage(PageResult.of(page, a -> {
            Item it = names.getOrDefault(a.getItemKind(), Map.of()).get(a.getItemCode());
            List<DeptVO> depts = byAdj.getOrDefault(a.getId(), List.of()).stream().map(r -> new DeptVO(r.getDeptKind(), r.getDeptId(),
                    Check.STORE.equals(r.getDeptKind()) ? access.deptLabel(r.getDeptId()) : pharmacyName(r.getDeptId(), en), r.getQty(), r.getAmount())).toList();
            return new AdjVO(a.getId(), a.getItemKind(), a.getItemCode(), a.getItemName(), it == null ? null : it.nameEn(), a.getSpec(), a.getUnit(),
                    a.getOldPrice(), a.getNewPrice(), a.getEffectiveAt(), a.getTotalQty(), a.getAmount(), depts);
        }), gain, loss);
    }

    private String pharmacyName(Long id, boolean en) {
        String n = en ? pharmacies.nameEn(id) : null;
        return n != null && !n.isBlank() ? n : pharmacies.name(id);
    }
}

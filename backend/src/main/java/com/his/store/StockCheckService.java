package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.Price;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.pharmacy.PharmacyAccess;
import com.his.pharmacy.StockService;
import com.his.security.CurrentUser;
import com.his.store.StoreEntities.Check;
import com.his.store.StoreEntities.CheckItem;
import com.his.store.StoreEntities.Stock;
import com.his.store.StoreEntities.StockLog;
import com.his.store.StoreItems.Item;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 按批次盘点（药库 dept_kind=STORE、药房 dept_kind=PHARMACY 共用）：生成盘点单时记下各批次账面数 → 录入实盘数（可多次保存）→ 提交 → 审核。
 * 不冻结库存：审核时按"实盘 − 账面"对批次做增减（盘盈 / 盘亏），记盘点流水；审核人不能是最后保存的人。
 * 同一库房（药房）同一类物资同时只能有一张未完成的盘点单。药房批次与调整通过药房模块的 StockService 完成。
 */
@Service
public class StockCheckService {
    static final int MAX_LINES = 3000;
    private final StoreMappers.CheckMapper checks;
    private final StoreMappers.CheckItemMapper lines;
    private final StoreMappers.StockMapper stocks;
    private final StoreAccess access;
    private final StoreStockService stock;
    private final StoreItems items;
    private final PharmacyAccess pharmacies;
    private final StockService pharmacyStock;
    private final SeqService seq;

    public StockCheckService(StoreMappers.CheckMapper checks, StoreMappers.CheckItemMapper lines, StoreMappers.StockMapper stocks, StoreAccess access,
                             StoreStockService stock, StoreItems items, PharmacyAccess pharmacies, StockService pharmacyStock, SeqService seq) {
        this.checks = checks; this.lines = lines; this.stocks = stocks; this.access = access; this.stock = stock; this.items = items;
        this.pharmacies = pharmacies; this.pharmacyStock = pharmacyStock; this.seq = seq;
    }

    /** scope：ALL 全盘（该库房全部有库存的批次）/ PART 抽盘（itemCodes 指定品种）。 */
    public record CreateForm(Long deptId, String itemKind, String scope, List<String> itemCodes, String remark) {}
    public record CountLine(Long id, BigDecimal actualQty, String remark) {}
    public record CountForm(List<CountLine> lines, String remark) {}

    public record CheckVO(Long id, String checkNo, String deptKind, Long deptId, String deptName, String itemKind, String scope, String status,
                          Integer itemCount, Integer countedCount, Integer diffCount, BigDecimal gainCost, BigDecimal lossCost, BigDecimal gainRetail,
                          BigDecimal lossRetail, String remark, Long makerId, String makerName, LocalDateTime createdAt, LocalDateTime submittedAt,
                          String reviewerName, LocalDateTime reviewedAt, String rejectReason, String cancelReason, boolean mine, Integer version) {}

    public record LineVO(Long id, Integer lineNo, Long lotId, String itemCode, String itemName, String spec, String manufacturer, String unit,
                         String packUnit, BigDecimal packQty, String batchNo, LocalDate expiryDate, String expiryState, String location,
                         BigDecimal costPrice, BigDecimal retailPrice, BigDecimal bookQty, BigDecimal actualQty, BigDecimal diffQty,
                         BigDecimal costAmount, BigDecimal retailAmount, String remark) {}

    public record Detail(CheckVO check, List<LineVO> lines) {}

    // ---------------------------------------------------------------- 查询

    public PageResult<CheckVO> page(PageQuery q, String deptKind, Long deptId, String status, LocalDate from, LocalDate to) {
        requireDept(deptKind, deptId, null);
        var w = new LambdaQueryWrapper<Check>().eq(Check::getDeptKind, deptKind).eq(Check::getDeptId, deptId)
                .ge(from != null, Check::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, Check::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(Check::getCreatedAt).orderByDesc(Check::getId);
        if (status != null && !status.isBlank()) w.in(Check::getStatus, Arrays.asList(status.split(",")));
        return PageResult.of(checks.selectPage(q.toPage(), w), this::toVO);
    }

    public Detail detail(String deptKind, Long id) {
        return detail(load(deptKind, id));
    }

    // ---------------------------------------------------------------- 制单

    @Transactional
    public Detail create(String deptKind, CreateForm f) {
        String kind = Check.PHARMACY.equals(deptKind) ? StoreEntities.DRUG : f.itemKind();
        requireDept(deptKind, f.deptId(), kind);
        String scope = Check.PART.equals(f.scope()) ? Check.PART : Check.ALL;
        Set<String> codes = new HashSet<>();
        if (Check.PART.equals(scope)) {
            if (f.itemCodes() != null) f.itemCodes().stream().filter(Objects::nonNull).map(String::trim).filter(c -> !c.isEmpty()).forEach(codes::add);
            if (codes.isEmpty()) throw new BizException("store.checkItemsRequired");
        }
        Check open = checks.selectOne(new LambdaQueryWrapper<Check>().eq(Check::getDeptKind, deptKind).eq(Check::getDeptId, f.deptId())
                .eq(Check::getItemKind, kind).in(Check::getStatus, Check.DRAFT, Check.SUBMITTED).last("LIMIT 1"));
        if (open != null) throw new BizException("store.checkOpen", open.getCheckNo());
        List<CheckItem> rows = Check.STORE.equals(deptKind) ? storeLots(f.deptId(), kind, codes) : pharmacyLots(f.deptId(), codes);
        if (rows.isEmpty()) throw new BizException("store.checkNoLots");
        if (rows.size() > MAX_LINES) throw new BizException("store.tooManyLines", MAX_LINES);
        Check c = new Check();
        c.setCheckNo(seq.next("STO_CHECK_NO"));
        c.setDeptKind(deptKind);
        c.setDeptId(f.deptId());
        c.setItemKind(kind);
        c.setScope(scope);
        c.setStatus(Check.DRAFT);
        c.setRemark(SupplierService.trim(f.remark(), 200));
        stampMaker(c);
        zeroTotals(c);
        c.setItemCount(rows.size());
        checks.insert(c);
        int no = 0;
        for (CheckItem r : rows) {
            r.setCheckId(c.getId());
            r.setLineNo(++no);
            lines.insert(r);
        }
        return detail(checks.selectById(c.getId()));
    }

    private List<CheckItem> storeLots(Long storeId, String kind, Set<String> codes) {
        List<Stock> lots = stocks.selectList(new LambdaQueryWrapper<Stock>().eq(Stock::getStoreId, storeId).eq(Stock::getItemKind, kind)
                .gt(Stock::getQty, BigDecimal.ZERO).in(!codes.isEmpty(), Stock::getItemCode, codes)
                .orderByAsc(Stock::getItemCode).orderByAsc(Stock::getExpiryDate).orderByAsc(Stock::getId));
        Map<String, Item> im = items.map(kind, lots.stream().map(Stock::getItemCode).distinct().toList());
        Map<String, Price> pm = items.retailPrices(kind, im.keySet());
        List<CheckItem> out = new ArrayList<>();
        for (Stock s : lots)
            out.add(line(im.get(s.getItemCode()), s.getItemCode(), s.getId(), s.getBatchNo(), s.getExpiryDate(), s.getLocation(), s.getCostPrice(),
                    s.getQty(), pm.get(s.getItemCode())));
        return out;
    }

    private List<CheckItem> pharmacyLots(Long pharmacyId, Set<String> codes) {
        List<StockService.LotVO> lots = pharmacyStock.lots(pharmacyId, null, null).stream()
                .filter(l -> codes.isEmpty() || codes.contains(l.drugCode())).toList();
        Map<String, Item> im = items.map(StoreEntities.DRUG, lots.stream().map(StockService.LotVO::drugCode).distinct().toList());
        Map<String, Price> pm = items.retailPrices(StoreEntities.DRUG, im.keySet());
        Map<String, String> loc = pharmacyStock.locations(pharmacyId);
        List<CheckItem> out = new ArrayList<>();
        for (StockService.LotVO l : lots)
            out.add(line(im.get(l.drugCode()), l.drugCode(), l.id(), l.batchNo(), l.expiryDate(), loc.get(l.drugCode()),
                    l.costPrice() == null ? BigDecimal.ZERO : l.costPrice(), l.qty(), pm.get(l.drugCode())));
        return out;
    }

    private static CheckItem line(Item it, String code, Long lotId, String batch, LocalDate expiry, String location, BigDecimal cost, BigDecimal qty, Price p) {
        CheckItem r = new CheckItem();
        r.setLotId(lotId);
        r.setItemCode(code);
        r.setItemName(it == null ? code : it.name());
        r.setSpec(it == null ? null : it.spec());
        r.setManufacturer(it == null ? null : it.manufacturer());
        r.setUnit(it == null ? null : it.unit());
        r.setPackUnit(it == null ? null : it.packUnit());
        r.setPackQty(it == null ? null : it.packQty());
        r.setBatchNo(batch);
        r.setExpiryDate(expiry);
        r.setLocation(location);
        r.setCostPrice(cost);
        r.setRetailPrice(p == null ? null : p.getUnitPrice());
        r.setBookQty(qty);
        return r;
    }

    /** 录入实盘数：只改传入的行；actualQty 为空表示清除已录入的数。 */
    @Transactional
    public Detail saveCounts(String deptKind, Long id, CountForm f) {
        Check c = load(deptKind, id);
        requireStatus(c, Check.DRAFT);
        Map<Long, CheckItem> byId = new HashMap<>();
        for (CheckItem r : items(c.getId())) byId.put(r.getId(), r);
        Map<String, Item> im = items.map(c.getItemKind(), byId.values().stream().map(CheckItem::getItemCode).distinct().toList());
        for (CountLine l : f == null || f.lines() == null ? List.<CountLine>of() : f.lines()) {
            if (l == null) continue;
            CheckItem r = byId.get(l.id());
            if (r == null) throw BizException.notFound("checkLine");
            BigDecimal a = l.actualQty();
            if (a != null) {
                if (a.signum() < 0) throw new BizException("store.actualNegative", r.getItemName(), r.getBatchNo());
                Item it = im.get(r.getItemCode());
                int dec = it == null ? 4 : it.qtyDecimals();
                if (a.stripTrailingZeros().scale() > dec) throw new BizException("store.qtyPrecision", r.getItemName(), dec);
            }
            setActual(r, a);
            r.setRemark(SupplierService.trim(l.remark(), 200));
            if (lines.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        }
        if (f != null && f.remark() != null) c.setRemark(SupplierService.trim(f.remark(), 200));
        stampMaker(c);
        saveTotals(c);
        return detail(checks.selectById(id));
    }

    /** 未录入的行按账面数填入（视为无差异）。 */
    @Transactional
    public Detail fillBook(String deptKind, Long id) {
        Check c = load(deptKind, id);
        requireStatus(c, Check.DRAFT);
        for (CheckItem r : items(c.getId())) {
            if (r.getActualQty() != null) continue;
            setActual(r, r.getBookQty());
            if (lines.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        }
        stampMaker(c);
        saveTotals(c);
        return detail(checks.selectById(id));
    }

    private static void setActual(CheckItem r, BigDecimal a) {
        r.setActualQty(a);
        if (a == null) { r.setDiffQty(null); r.setCostAmount(null); r.setRetailAmount(null); return; }
        BigDecimal d = a.subtract(r.getBookQty());
        r.setDiffQty(d);
        r.setCostAmount(d.multiply(r.getCostPrice()).setScale(2, RoundingMode.HALF_UP));
        r.setRetailAmount(r.getRetailPrice() == null ? null : d.multiply(r.getRetailPrice()).setScale(2, RoundingMode.HALF_UP));
    }

    // ---------------------------------------------------------------- 流转

    @Transactional
    public Detail submit(String deptKind, Long id) {
        Check c = load(deptKind, id);
        requireStatus(c, Check.DRAFT);
        long missing = items(c.getId()).stream().filter(r -> r.getActualQty() == null).count();
        if (missing > 0) throw new BizException("store.checkUncounted", missing);
        c.setStatus(Check.SUBMITTED);
        c.setSubmittedAt(LocalDateTime.now());
        save(c);
        return detail(checks.selectById(id));
    }

    @Transactional
    public Detail withdraw(String deptKind, Long id) {
        Check c = load(deptKind, id);
        requireStatus(c, Check.SUBMITTED);
        if (!Objects.equals(c.getMakerId(), CurrentUser.get().userId())) throw new BizException(HttpStatus.FORBIDDEN, "store.onlyMakerWithdraw");
        c.setStatus(Check.DRAFT);
        c.setSubmittedAt(null);
        save(c);
        return detail(checks.selectById(id));
    }

    @Transactional
    public Detail reject(String deptKind, Long id, String reason) {
        Check c = load(deptKind, id);
        requireStatus(c, Check.SUBMITTED);
        requireNotMaker(c);
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.rejectReasonRequired");
        c.setStatus(Check.DRAFT);
        c.setSubmittedAt(null);
        c.setRejectReason(r);
        save(c);
        return detail(checks.selectById(id));
    }

    @Transactional
    public Detail cancel(String deptKind, Long id, String reason) {
        Check c = load(deptKind, id);
        requireStatus(c, Check.DRAFT);
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.cancelReasonRequired");
        c.setStatus(Check.CANCELLED);
        c.setCancelReason(r);
        save(c);
        return detail(checks.selectById(id));
    }

    /** 审核：先改状态（乐观锁防重复审核），再按差异逐批次增减；零售价按审核时的现行价重算。 */
    @Transactional
    public Detail review(String deptKind, Long id) {
        Check c = load(deptKind, id);
        requireStatus(c, Check.SUBMITTED);
        requireNotMaker(c);
        var u = CurrentUser.get();
        c.setStatus(Check.REVIEWED);
        c.setReviewerId(u.userId());
        c.setReviewerName(u.displayName());
        c.setReviewedAt(LocalDateTime.now());
        c.setRejectReason(null);
        save(c);
        List<CheckItem> rows = items(c.getId());
        Map<String, Price> pm = items.retailPrices(c.getItemKind(), rows.stream().map(CheckItem::getItemCode).distinct().toList());
        for (CheckItem r : rows) {
            Price p = pm.get(r.getItemCode());
            r.setRetailPrice(p == null ? null : p.getUnitPrice());
            setActual(r, r.getActualQty());
            if (lines.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
            if (r.getDiffQty() == null || r.getDiffQty().signum() == 0) continue;
            String remark = r.getRemark();
            if (Check.STORE.equals(c.getDeptKind())) {
                Stock lot = stocks.selectById(r.getLotId());
                if (lot == null) throw BizException.notFound("stockLot");
                stock.change(lot, r.getDiffQty(), StockLog.CHECK, "CHECK", c.getId(), c.getCheckNo(), remark);
            } else {
                pharmacyStock.adjustLot(r.getLotId(), r.getDiffQty(), c.getId(), c.getCheckNo(), remark);
            }
        }
        saveTotals(checks.selectById(id));
        return detail(checks.selectById(id));
    }

    // ---------------------------------------------------------------- 工具

    private Check load(String deptKind, Long id) {
        Check c = id == null ? null : checks.selectById(id);
        if (c == null || !c.getDeptKind().equals(deptKind)) throw BizException.notFound("stockCheck");
        requireDept(deptKind, c.getDeptId(), c.getItemKind());
        return c;
    }

    private void requireDept(String deptKind, Long deptId, String kind) {
        if (Check.STORE.equals(deptKind)) {
            if (kind == null) access.require(deptId); else access.require(deptId, kind);
        } else if (Check.PHARMACY.equals(deptKind)) {
            pharmacies.require(deptId);
        } else throw new BizException("error.validation", "deptKind");
    }

    private List<CheckItem> items(Long checkId) {
        return lines.selectList(new LambdaQueryWrapper<CheckItem>().eq(CheckItem::getCheckId, checkId).orderByAsc(CheckItem::getLineNo));
    }

    private static void requireStatus(Check c, String... st) {
        if (!Arrays.asList(st).contains(c.getStatus())) throw new BizException("store.statusInvalid", c.getCheckNo());
    }

    private static void requireNotMaker(Check c) {
        if (Objects.equals(c.getMakerId(), CurrentUser.get().userId())) throw new BizException(HttpStatus.FORBIDDEN, "store.reviewerIsMaker");
    }

    private static void stampMaker(Check c) {
        var u = CurrentUser.get();
        c.setMakerId(u.userId());
        c.setMakerName(u.displayName());
    }

    private static void zeroTotals(Check c) {
        c.setItemCount(0); c.setCountedCount(0); c.setDiffCount(0);
        c.setGainCost(BigDecimal.ZERO); c.setLossCost(BigDecimal.ZERO); c.setGainRetail(BigDecimal.ZERO); c.setLossRetail(BigDecimal.ZERO);
    }

    private void saveTotals(Check c) {
        zeroTotals(c);
        List<CheckItem> rows = items(c.getId());
        c.setItemCount(rows.size());
        int counted = 0, diff = 0;
        for (CheckItem r : rows) {
            if (r.getActualQty() == null) continue;
            counted++;
            if (r.getDiffQty().signum() == 0) continue;
            diff++;
            BigDecimal cost = r.getCostAmount(), retail = r.getRetailAmount() == null ? BigDecimal.ZERO : r.getRetailAmount();
            if (r.getDiffQty().signum() > 0) { c.setGainCost(c.getGainCost().add(cost)); c.setGainRetail(c.getGainRetail().add(retail)); }
            else { c.setLossCost(c.getLossCost().add(cost.negate())); c.setLossRetail(c.getLossRetail().add(retail.negate())); }
        }
        c.setCountedCount(counted);
        c.setDiffCount(diff);
        save(c);
    }

    private void save(Check c) {
        if (checks.updateById(c) != 1) throw new BizException("error.concurrentUpdate");
    }

    private Detail detail(Check c) {
        List<LineVO> out = items(c.getId()).stream().map(r -> new LineVO(r.getId(), r.getLineNo(), r.getLotId(), r.getItemCode(), r.getItemName(),
                r.getSpec(), r.getManufacturer(), r.getUnit(), r.getPackUnit(), r.getPackQty(), r.getBatchNo(), r.getExpiryDate(),
                stock.expiryState(r.getExpiryDate()), r.getLocation(), r.getCostPrice(), r.getRetailPrice(), r.getBookQty(), r.getActualQty(),
                r.getDiffQty(), r.getCostAmount(), r.getRetailAmount(), r.getRemark())).toList();
        return new Detail(toVO(c), out);
    }

    private CheckVO toVO(Check c) {
        Long me = CurrentUser.idOrNull();
        return new CheckVO(c.getId(), c.getCheckNo(), c.getDeptKind(), c.getDeptId(), access.deptLabel(c.getDeptId()), c.getItemKind(), c.getScope(),
                c.getStatus(), c.getItemCount(), c.getCountedCount(), c.getDiffCount(), c.getGainCost(), c.getLossCost(), c.getGainRetail(),
                c.getLossRetail(), c.getRemark(), c.getMakerId(), c.getMakerName(), c.getCreatedAt(), c.getSubmittedAt(), c.getReviewerName(),
                c.getReviewedAt(), c.getRejectReason(), c.getCancelReason(), me != null && me.equals(c.getMakerId()), c.getVersion());
    }
}

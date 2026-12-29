package com.his.catalog;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.CatalogServices.ChargeItemService;
import com.his.catalog.CatalogServices.DrugService;
import com.his.catalog.CatalogServices.MaterialService;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.security.CurrentUser;
import com.his.system.service.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import com.his.common.i18n.Messages;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 价格管理（PLT-07）：提交调价 → 审批生效；已审批价格不可修改，只能被新价格截断或在生效前撤销。
 * 同一项目已审批的价格时段不重叠；未生效价格、空档期间不能收费。
 */
@Service
public class PriceService {
    public static final Set<String> TYPES = Set.of("CHARGE", "DRUG", "MATERIAL");
    private final CatalogMappers.PriceMapper mapper;
    private final ChargeItemService charges;
    private final DrugService drugs;
    private final MaterialService materials;
    private final UserService users;
    private final Messages messages;

    public PriceService(CatalogMappers.PriceMapper mapper, ChargeItemService charges, DrugService drugs,
                        MaterialService materials, UserService users, Messages messages) {
        this.mapper = mapper; this.charges = charges; this.drugs = drugs; this.materials = materials; this.users = users;
        this.messages = messages;
    }

    /** 计价对象的统一视图。 */
    public record ItemInfo(String itemType, String code, String name, String nameEn, String spec, String unit,
                           String packUnit, BigDecimal packQty, int priceDecimals, int qtyDecimals, int status) {}

    public record PriceVO(Long id, String itemType, String itemCode, String itemName, String itemNameEn, String unit,
                          String packUnit, BigDecimal packQty, String priceVersion, BigDecimal packPrice,
                          BigDecimal unitPrice, BigDecimal insurancePrice, LocalDateTime effectiveFrom,
                          LocalDateTime effectiveTo, String status, String phase, String reason,
                          String submittedByName, LocalDateTime submittedAt, String reviewedByName,
                          LocalDateTime reviewedAt, String reviewComment, boolean effectiveOnApproval) {}

    /** 价目表行：项目 + 当前价 + 下一个未来价 + 待审批数。 */
    public record PriceListRow(ItemInfo item, PriceVO current, PriceVO next, long pendingCount) {}

    public record SubmitForm(String itemType, String itemCode, BigDecimal packPrice, BigDecimal unitPrice,
                             BigDecimal insurancePrice, LocalDateTime effectiveFrom, LocalDateTime effectiveTo, String reason) {}

    public record Quote(String itemType, String itemCode, String itemName, String unit, BigDecimal qty,
                        Long priceId, String priceVersion, BigDecimal unitPrice, BigDecimal insurancePrice,
                        BigDecimal amount, BigDecimal selfPayExcess) {}

    // ---------------- 项目解析 ----------------
    private static void checkType(String type) {
        if (type == null || !TYPES.contains(type)) throw new BizException("error.validation", "itemType");
    }

    public ItemInfo item(String type, String code) {
        ItemInfo i = items(type, List.of(code)).get(code);
        if (i == null) throw new BizException("catalog.codeNotFound", code);
        return i;
    }

    public Map<String, ItemInfo> items(String type, Collection<String> codes) {
        checkType(type);
        Map<String, ItemInfo> m = new HashMap<>();
        switch (type) {
            case "CHARGE" -> charges.mapByCodes(codes).forEach((k, c) -> m.put(k, new ItemInfo(type, k, c.getName(), c.getNameEn(),
                    null, c.getUnit(), null, null, c.getPriceDecimals(), c.getQtyDecimals(), c.getStatus())));
            case "DRUG" -> drugs.mapByCodes(codes).forEach((k, d) -> m.put(k, new ItemInfo(type, k, d.getName(), d.getNameEn(),
                    d.getSpec(), d.getUnit(), d.getPackUnit(), d.getPackQty(), d.getPriceDecimals(), d.getQtyDecimals(), d.getStatus())));
            default -> materials.mapByCodes(codes).forEach((k, d) -> m.put(k, new ItemInfo(type, k, d.getName(), d.getNameEn(),
                    d.getSpec(), d.getUnit(), d.getPackUnit(), d.getPackQty(), d.getPriceDecimals(), d.getQtyDecimals(), d.getStatus())));
        }
        return m;
    }

    // ---------------- 查询 ----------------
    /** 收费时取价：指定时刻有效的已审批价格；无有效价格返回 null（不能收费）。 */
    public Price priceAt(String type, String code, LocalDateTime at) {
        return mapper.selectOne(new LambdaQueryWrapper<Price>()
                .eq(Price::getItemType, type).eq(Price::getItemCode, code).eq(Price::getStatus, "APPROVED")
                .le(Price::getEffectiveFrom, at)
                .and(w -> w.isNull(Price::getEffectiveTo).or().gt(Price::getEffectiveTo, at))
                .last("LIMIT 1"));
    }

    public Map<String, Price> pricesAt(String type, Collection<String> codes, LocalDateTime at) {
        if (codes.isEmpty()) return Map.of();
        return mapper.selectList(new LambdaQueryWrapper<Price>()
                        .eq(Price::getItemType, type).in(Price::getItemCode, codes).eq(Price::getStatus, "APPROVED")
                        .le(Price::getEffectiveFrom, at)
                        .and(w -> w.isNull(Price::getEffectiveTo).or().gt(Price::getEffectiveTo, at)))
                .stream().collect(Collectors.toMap(Price::getItemCode, p -> p, (a, b) -> a));
    }

    /** 生效时刻在 (from, to] 内的已审核价格（调价损益按生效时刻逐条计算）。 */
    public List<Price> effectiveBetween(Collection<String> types, LocalDateTime from, LocalDateTime to) {
        return mapper.selectList(new LambdaQueryWrapper<Price>().in(Price::getItemType, types).eq(Price::getStatus, "APPROVED")
                .gt(Price::getEffectiveFrom, from).le(Price::getEffectiveFrom, to).orderByAsc(Price::getEffectiveFrom).orderByAsc(Price::getId));
    }

    public Quote quote(String type, String code, BigDecimal qty, LocalDateTime at) {
        ItemInfo item = item(type, code);
        if (!PriceCalc.qtyAllowed(qty, item.qtyDecimals())) throw new BizException("price.qtyPrecision", item.qtyDecimals());
        Price p = priceAt(type, code, at == null ? LocalDateTime.now() : at);
        if (p == null) throw new BizException("price.noValidPrice", item.name());
        return new Quote(type, code, item.name(), item.unit(), qty, p.getId(), p.getPriceVersion(), p.getUnitPrice(),
                p.getInsurancePrice(), PriceCalc.amount(p.getUnitPrice(), qty),
                PriceCalc.selfPayExcess(p.getUnitPrice(), p.getInsurancePrice(), qty));
    }

    public List<PriceVO> history(String type, String code) {
        checkType(type);
        return toVOs(mapper.selectList(new LambdaQueryWrapper<Price>().eq(Price::getItemType, type).eq(Price::getItemCode, code)
                .orderByDesc(Price::getEffectiveFrom).orderByDesc(Price::getCreatedAt)));
    }

    public PageResult<PriceVO> page(PageQuery q, String status, String type) {
        var w = new LambdaQueryWrapper<Price>()
                .eq(status != null && !status.isBlank(), Price::getStatus, status)
                .eq(type != null && !type.isBlank(), Price::getItemType, type)
                .orderByDesc(Price::getCreatedAt);
        var p = mapper.selectPage(q.toPage(), w);
        return PageResult.of(p, toVOs(p.getRecords()));
    }

    /** 价目表：分页列出某类项目及其当前价、下一个未来价。 */
    public PageResult<PriceListRow> priceList(PageQuery q, String type, String keyword) {
        checkType(type);
        PageResult<? extends CatalogEntity> page = switch (type) {
            case "CHARGE" -> charges.page(q, keyword, null, null);
            case "DRUG" -> drugs.page(q, keyword, null, null);
            default -> materials.page(q, keyword, null, null);
        };
        List<String> codes = page.records().stream().map(CatalogEntity::getCode).toList();
        Map<String, ItemInfo> infos = items(type, codes);
        LocalDateTime now = LocalDateTime.now();
        List<Price> all = codes.isEmpty() ? List.of() : mapper.selectList(new LambdaQueryWrapper<Price>()
                .eq(Price::getItemType, type).in(Price::getItemCode, codes).in(Price::getStatus, "APPROVED", "PENDING")
                .orderByAsc(Price::getEffectiveFrom));
        Map<String, List<Price>> byCode = all.stream().collect(Collectors.groupingBy(Price::getItemCode));
        Map<Long, String> names = Map.of();
        List<PriceListRow> rows = new ArrayList<>();
        for (String c : codes) {
            List<Price> ps = byCode.getOrDefault(c, List.of());
            Price cur = ps.stream().filter(p -> "APPROVED".equals(p.getStatus()) && covers(p, now)).findFirst().orElse(null);
            Price next = ps.stream().filter(p -> "APPROVED".equals(p.getStatus()) && p.getEffectiveFrom().isAfter(now)).findFirst().orElse(null);
            long pending = ps.stream().filter(p -> "PENDING".equals(p.getStatus())).count();
            rows.add(new PriceListRow(infos.get(c), cur == null ? null : toVO(cur, infos.get(c), names, now),
                    next == null ? null : toVO(next, infos.get(c), names, now), pending));
        }
        return new PageResult<>(page.total(), page.page(), page.size(), rows);
    }

    private static boolean covers(Price p, LocalDateTime at) {
        return !p.getEffectiveFrom().isAfter(at) && (p.getEffectiveTo() == null || p.getEffectiveTo().isAfter(at));
    }

    private List<PriceVO> toVOs(List<Price> list) {
        Map<String, Map<String, ItemInfo>> infos = new HashMap<>();
        list.stream().collect(Collectors.groupingBy(Price::getItemType))
                .forEach((t, ps) -> infos.put(t, items(t, ps.stream().map(Price::getItemCode).collect(Collectors.toSet()))));
        Set<Long> uids = new HashSet<>();
        list.forEach(p -> { uids.add(p.getSubmittedBy()); uids.add(p.getReviewedBy()); });
        Map<Long, String> names = users.displayNames(uids);
        LocalDateTime now = LocalDateTime.now();
        return list.stream().map(p -> toVO(p, infos.getOrDefault(p.getItemType(), Map.of()).get(p.getItemCode()), names, now)).toList();
    }

    private static PriceVO toVO(Price p, ItemInfo i, Map<Long, String> names, LocalDateTime now) {
        String phase = null;
        if ("APPROVED".equals(p.getStatus())) {
            phase = p.getEffectiveFrom().isAfter(now) ? "FUTURE" : covers(p, now) ? "CURRENT" : "EXPIRED";
        }
        return new PriceVO(p.getId(), p.getItemType(), p.getItemCode(), i == null ? null : i.name(), i == null ? null : i.nameEn(),
                i == null ? null : i.unit(), i == null ? null : i.packUnit(), i == null ? null : i.packQty(),
                p.getPriceVersion(), p.getPackPrice(), p.getUnitPrice(), p.getInsurancePrice(), p.getEffectiveFrom(),
                p.getEffectiveTo(), p.getStatus(), phase, p.getReason(), nameOf(names, p.getSubmittedBy()), p.getSubmittedAt(),
                nameOf(names, p.getReviewedBy()), p.getReviewedAt(), p.getReviewComment(),
                Integer.valueOf(1).equals(p.getEffectiveOnApproval()));
    }

    private static String nameOf(Map<Long, String> names, Long id) {
        return id == null ? null : names.get(id);
    }

    // ---------------- 调价流程 ----------------
    @Transactional
    public PriceVO submit(SubmitForm f) {
        checkType(f.itemType());
        ItemInfo item = item(f.itemType(), f.itemCode());
        if (f.reason() == null || f.reason().isBlank()) throw new BizException("price.reasonRequired");
        // 不指定生效时间：审批通过即生效（先记为提交时刻，审批时改为审批时刻）
        boolean onApproval = f.effectiveFrom() == null;
        LocalDateTime from = onApproval ? LocalDateTime.now().withNano(0) : f.effectiveFrom();
        if (!onApproval && from.isBefore(LocalDateTime.now().minusMinutes(1))) throw new BizException("price.effectiveInPast");
        if (f.effectiveTo() != null && !f.effectiveTo().isAfter(from)) throw new BizException("price.invalidPeriod");

        BigDecimal unit;
        BigDecimal pack = null;
        if (f.packPrice() != null && !"CHARGE".equals(f.itemType())) {
            if (f.packPrice().signum() < 0 || !PriceCalc.scaleWithin(f.packPrice(), 4)) throw new BizException("error.validation", "packPrice");
            pack = f.packPrice();
            unit = PriceCalc.unitFromPack(pack, item.packQty(), item.priceDecimals());
        } else {
            unit = f.unitPrice();
            if (unit == null || unit.signum() < 0) throw new BizException("error.validation", "unitPrice");
            if (!PriceCalc.scaleWithin(unit, item.priceDecimals())) throw new BizException("price.tooManyDecimals", item.priceDecimals());
        }
        if (f.insurancePrice() != null && (f.insurancePrice().signum() < 0 || !PriceCalc.scaleWithin(f.insurancePrice(), 4)))
            throw new BizException("error.validation", "insurancePrice");

        Price p = new Price();
        p.setItemType(f.itemType());
        p.setItemCode(item.code());
        p.setPriceVersion(nextVersion(f.itemType(), item.code()));
        p.setPackPrice(pack);
        p.setUnitPrice(unit);
        p.setInsurancePrice(f.insurancePrice());
        p.setEffectiveFrom(from);
        p.setEffectiveOnApproval(onApproval ? 1 : 0);
        p.setEffectiveTo(f.effectiveTo());
        p.setStatus("PENDING");
        p.setReason(f.reason().trim());
        p.setSubmittedBy(CurrentUser.idOrNull());
        p.setSubmittedAt(LocalDateTime.now());
        // 提前发现时段冲突，避免审批时才失败
        checkConflicts(p, approved(p.getItemType(), p.getItemCode(), false));
        mapper.insert(p);
        return toVOs(List.of(p)).getFirst();
    }

    private String nextVersion(String type, String code) {
        long n = mapper.selectCount(new LambdaQueryWrapper<Price>().eq(Price::getItemType, type).eq(Price::getItemCode, code));
        return String.format("V%02d", n + 1);
    }

    private List<Price> approved(String type, String code, boolean forUpdate) {
        var w = new LambdaQueryWrapper<Price>().eq(Price::getItemType, type).eq(Price::getItemCode, code)
                .eq(Price::getStatus, "APPROVED").orderByAsc(Price::getEffectiveFrom);
        if (forUpdate) w.last("FOR UPDATE");
        return mapper.selectList(w);
    }

    /** 新价格的时段内不能已有其他已审批价格开始（之前开始的会被截断）。 */
    private static void checkConflicts(Price p, List<Price> approved) {
        for (Price a : approved) {
            boolean startsInside = !a.getEffectiveFrom().isBefore(p.getEffectiveFrom())
                    && (p.getEffectiveTo() == null || a.getEffectiveFrom().isBefore(p.getEffectiveTo()));
            if (startsInside) throw new BizException(HttpStatus.CONFLICT, "price.overlap", a.getPriceVersion(), a.getEffectiveFrom());
        }
    }

    private Price getPending(Long id) {
        Price p = mapper.selectById(id);
        if (p == null) throw BizException.notFound("price");
        if (!"PENDING".equals(p.getStatus())) throw new BizException("price.notPending");
        return p;
    }

    @Transactional
    public void approve(Long id, String comment) {
        Price p = getPending(id);
        Long me = CurrentUser.idOrNull();
        if (p.getSubmittedBy() != null && p.getSubmittedBy().equals(me)) throw new BizException("price.selfApprove");
        LocalDateTime now = LocalDateTime.now();
        if (Integer.valueOf(1).equals(p.getEffectiveOnApproval())) {
            p.setEffectiveFrom(now.withNano(0));
            if (p.getEffectiveTo() != null && !p.getEffectiveTo().isAfter(p.getEffectiveFrom())) throw new BizException("price.invalidPeriod");
        } else if (p.getEffectiveFrom().isBefore(now.minusMinutes(1))) {
            throw new BizException("price.effectiveInPast");
        }
        List<Price> approved = approved(p.getItemType(), p.getItemCode(), true);
        checkConflicts(p, approved);
        // 截断覆盖新价格生效时刻的旧价格；若旧价格结束得比新价格晚，则在新价格结束后自动延续旧价格
        for (Price a : approved) {
            if (a.getEffectiveFrom().isBefore(p.getEffectiveFrom())
                    && (a.getEffectiveTo() == null || a.getEffectiveTo().isAfter(p.getEffectiveFrom()))) {
                if (p.getEffectiveTo() != null && (a.getEffectiveTo() == null || a.getEffectiveTo().isAfter(p.getEffectiveTo()))) {
                    Price cont = new Price();
                    cont.setItemType(a.getItemType());
                    cont.setItemCode(a.getItemCode());
                    cont.setPriceVersion(a.getPriceVersion());
                    cont.setPackPrice(a.getPackPrice());
                    cont.setUnitPrice(a.getUnitPrice());
                    cont.setInsurancePrice(a.getInsurancePrice());
                    cont.setEffectiveFrom(p.getEffectiveTo());
                    cont.setEffectiveTo(a.getEffectiveTo());
                    cont.setStatus("APPROVED");
                    cont.setReason(a.getReason());
                    cont.setSubmittedBy(a.getSubmittedBy());
                    cont.setSubmittedAt(a.getSubmittedAt());
                    cont.setReviewedBy(me);
                    cont.setReviewedAt(now);
                    cont.setReviewComment("AUTO_CONTINUE");
                    mapper.insert(cont);
                }
                a.setEffectiveTo(p.getEffectiveFrom());
                mapper.updateById(a);
            }
        }
        p.setStatus("APPROVED");
        p.setReviewedBy(me);
        p.setReviewedAt(now);
        p.setReviewComment(comment);
        mapper.updateById(p);
    }

    /** 批量审批：全部成功才提交；失败时指出是哪个项目。 */
    @Transactional
    public int approveBatch(List<Long> ids, String comment) {
        if (ids == null || ids.isEmpty()) throw new BizException("error.validation", "ids");
        if (ids.size() > 1000) throw new BizException("price.batchTooLarge", 1000);
        for (Long id : new LinkedHashSet<>(ids)) {
            Price p = mapper.selectById(id);
            try {
                approve(id, comment);
            } catch (BizException e) {
                throw new BizException(e.getStatus(), "price.batchItemFailed", p == null ? String.valueOf(id) : p.getItemCode(),
                        messages.get(e.getMessageKey(), e.getArgs()));
            }
        }
        return ids.size();
    }

    @Transactional
    public void reject(Long id, String comment) {
        if (comment == null || comment.isBlank()) throw new BizException("price.commentRequired");
        Price p = getPending(id);
        p.setStatus("REJECTED");
        p.setReviewedBy(CurrentUser.idOrNull());
        p.setReviewedAt(LocalDateTime.now());
        p.setReviewComment(comment.trim());
        mapper.updateById(p);
    }

    /** 撤回待审批的调价申请。 */
    @Transactional
    public void withdraw(Long id) {
        Price p = getPending(id);
        p.setStatus("VOID");
        mapper.updateById(p);
    }

    /** 撤销尚未生效的已审批价格；紧邻的上一个价格顺延到被撤销价格的结束时间。 */
    @Transactional
    public void revoke(Long id, String comment) {
        if (comment == null || comment.isBlank()) throw new BizException("price.commentRequired");
        Price p = mapper.selectById(id);
        if (p == null) throw BizException.notFound("price");
        if (!"APPROVED".equals(p.getStatus()) || !p.getEffectiveFrom().isAfter(LocalDateTime.now()))
            throw new BizException("price.onlyFutureRevocable");
        List<Price> approved = approved(p.getItemType(), p.getItemCode(), true);
        approved.stream().filter(a -> p.getEffectiveFrom().equals(a.getEffectiveTo())).findFirst().ifPresent(prev -> {
            prev.setEffectiveTo(p.getEffectiveTo());
            mapper.updateById(prev);
        });
        p.setStatus("VOID");
        p.setReviewComment(comment.trim());
        mapper.updateById(p);
    }
}

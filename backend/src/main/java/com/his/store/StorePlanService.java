package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.security.CurrentUser;
import com.his.store.StoreEntities.Doc;
import com.his.store.StoreEntities.ItemLimit;
import com.his.store.StoreEntities.Plan;
import com.his.store.StoreEntities.PlanItem;
import com.his.store.StoreEntities.Supplier;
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
 * 库存上下限与采购计划（MAT-01 / MAT-04）。
 * 采购建议：可用库存 + 在途 − 药房待发请领 低于下限的，补到上限（没设上限补到下限）；没设上下限但请领不够发的，补足请领。
 * 在途 = 未审核入库单 + 待审核 / 已审核计划中尚未开入库单的数量。数量按整包装向上取整，供应商与预计进价取最近一次入库。
 * 计划：制单 → 提交 → 审核（审核人不能是制单人）→ 入库单引用计划 → 全部到货自动"已到齐"，或手工关闭。
 */
@Service
public class StorePlanService {
    static final int MAX_LINES = 500;
    private final StoreMappers.PlanMapper plans;
    private final StoreMappers.PlanItemMapper planItems;
    private final StoreMappers.ItemLimitMapper limits;
    private final StoreMappers.StatMapper stat;
    private final StoreMappers.DocMapper docs;
    private final StoreAccess access;
    private final StoreItems items;
    private final SupplierService suppliers;
    private final SeqService seq;

    public StorePlanService(StoreMappers.PlanMapper plans, StoreMappers.PlanItemMapper planItems, StoreMappers.ItemLimitMapper limits,
                            StoreMappers.StatMapper stat, StoreMappers.DocMapper docs, StoreAccess access, StoreItems items, SupplierService suppliers,
                            SeqService seq) {
        this.plans = plans; this.planItems = planItems; this.limits = limits; this.stat = stat; this.docs = docs; this.access = access;
        this.items = items; this.suppliers = suppliers; this.seq = seq;
    }

    // ---------------------------------------------------------------- 上下限

    /** state：LOW 低于下限 / OVER 超出上限 / OK。stockQty 为可用库存（未过期）。 */
    public record LimitVO(Long id, String itemCode, String itemName, String itemNameEn, String spec, String unit, String packUnit, BigDecimal packQty,
                          BigDecimal lowLimit, BigDecimal highLimit, BigDecimal stockQty, String state) {}
    public record LimitForm(Long storeId, String itemKind, String itemCode, BigDecimal lowLimit, BigDecimal highLimit) {}

    public List<LimitVO> limits(Long storeId, String kind, String keyword) {
        access.require(storeId, kind);
        List<ItemLimit> rows = activeLimits(storeId, kind);
        Map<String, Item> im = items.map(kind, rows.stream().map(ItemLimit::getItemCode).toList());
        Map<String, BigDecimal> usable = qtyMap(stat.usable(storeId, kind));
        String k = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        return rows.stream().filter(r -> k.isEmpty() || r.getItemCode().toLowerCase(Locale.ROOT).startsWith(k) || matches(im.get(r.getItemCode()), k))
                .sorted(Comparator.comparing(ItemLimit::getItemCode))
                .map(r -> limitVO(r, im.get(r.getItemCode()), usable.getOrDefault(r.getItemCode(), BigDecimal.ZERO))).toList();
    }

    /** 设置上下限（两者都为空即取消）。 */
    @Transactional
    public LimitVO saveLimit(LimitForm f) {
        access.require(f.storeId(), f.itemKind());
        Item it = items.require(f.itemKind(), f.itemCode());
        BigDecimal low = f.lowLimit(), high = f.highLimit();
        if ((low != null && low.signum() < 0) || (high != null && high.signum() < 0)) throw new BizException("store.qtyPositive");
        if (low != null && high != null && high.compareTo(low) < 0) throw new BizException("store.highBelowLow");
        ItemLimit r = limits.selectOne(new LambdaQueryWrapper<ItemLimit>().eq(ItemLimit::getStoreId, f.storeId())
                .eq(ItemLimit::getItemKind, f.itemKind()).eq(ItemLimit::getItemCode, it.code()));
        if (r == null) {
            r = new ItemLimit();
            r.setStoreId(f.storeId());
            r.setItemKind(f.itemKind());
            r.setItemCode(it.code());
            r.setLowLimit(low);
            r.setHighLimit(high);
            limits.insert(r);
        } else {
            r.setLowLimit(low);
            r.setHighLimit(high);
            if (limits.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        }
        BigDecimal usable = qtyMap(stat.usable(f.storeId(), f.itemKind())).getOrDefault(it.code(), BigDecimal.ZERO);
        return limitVO(r, it, usable);
    }

    List<ItemLimit> activeLimits(Long storeId, String kind) {
        return limits.selectList(new LambdaQueryWrapper<ItemLimit>().eq(ItemLimit::getStoreId, storeId).eq(ItemLimit::getItemKind, kind)
                .and(w -> w.isNotNull(ItemLimit::getLowLimit).or().isNotNull(ItemLimit::getHighLimit)));
    }

    private static LimitVO limitVO(ItemLimit r, Item i, BigDecimal usable) {
        String state = r.getLowLimit() != null && usable.compareTo(r.getLowLimit()) < 0 ? "LOW"
                : r.getHighLimit() != null && usable.compareTo(r.getHighLimit()) > 0 ? "OVER" : "OK";
        return new LimitVO(r.getId(), r.getItemCode(), i == null ? r.getItemCode() : i.name(), i == null ? null : i.nameEn(), i == null ? null : i.spec(),
                i == null ? null : i.unit(), i == null ? null : i.packUnit(), i == null ? null : i.packQty(), r.getLowLimit(), r.getHighLimit(), usable, state);
    }

    // ---------------------------------------------------------------- 采购建议

    /** 一个品种的库存情况（最小单位）。 */
    record Metric(BigDecimal stock, BigDecimal onOrder, BigDecimal demand, BigDecimal low, BigDecimal high) {}

    /** reason：LOW 低于下限 / DEMAND 请领不够发。 */
    public record SuggestRow(String itemCode, String itemName, String itemNameEn, String spec, String manufacturer, String unit, String packUnit,
                             BigDecimal packQty, BigDecimal stockQty, BigDecimal onOrderQty, BigDecimal demandQty, BigDecimal lowLimit,
                             BigDecimal highLimit, String unitType, BigDecimal qty, BigDecimal baseQty, BigDecimal estPrice, Long supplierId,
                             String supplierName, String reason) {}

    Map<String, Metric> metrics(Long storeId, String kind) {
        Map<String, BigDecimal> usable = qtyMap(stat.usable(storeId, kind));
        Map<String, BigDecimal> onOrder = qtyMap(stat.pendingIn(storeId, kind));
        // 计划中尚未开入库单的部分
        List<Map<String, Object>> planned = stat.openPlans(storeId, kind);
        if (!planned.isEmpty()) {
            Set<Long> ids = new HashSet<>();
            planned.forEach(m -> ids.add(((Number) m.get("plan")).longValue()));
            Map<String, BigDecimal> linked = new HashMap<>();
            for (Map<String, Object> m : stat.planIn(ids, List.of(Doc.DRAFT, Doc.SUBMITTED, Doc.REVIEWED)))
                linked.merge(m.get("plan") + "|" + m.get("code"), num(m.get("qty")), BigDecimal::add);
            for (Map<String, Object> m : planned) {
                String code = (String) m.get("code");
                BigDecimal left = num(m.get("qty")).subtract(linked.getOrDefault(m.get("plan") + "|" + code, BigDecimal.ZERO));
                if (left.signum() > 0) onOrder.merge(code, left, BigDecimal::add);
            }
        }
        Map<String, BigDecimal> demand = StoreEntities.DRUG.equals(kind) ? qtyMap(stat.demand(storeId)) : Map.of();
        Map<String, Metric> out = new HashMap<>();
        Set<String> codes = new HashSet<>(usable.keySet());
        codes.addAll(onOrder.keySet());
        codes.addAll(demand.keySet());
        Map<String, ItemLimit> lm = new HashMap<>();
        activeLimits(storeId, kind).forEach(l -> { lm.put(l.getItemCode(), l); codes.add(l.getItemCode()); });
        for (String c : codes) {
            ItemLimit l = lm.get(c);
            out.put(c, new Metric(usable.getOrDefault(c, BigDecimal.ZERO), onOrder.getOrDefault(c, BigDecimal.ZERO), demand.getOrDefault(c, BigDecimal.ZERO),
                    l == null ? null : l.getLowLimit(), l == null ? null : l.getHighLimit()));
        }
        return out;
    }

    public List<SuggestRow> suggest(Long storeId, String kind) {
        access.require(storeId, kind);
        Map<String, Metric> mm = metrics(storeId, kind);
        Map<String, BigDecimal> need = new LinkedHashMap<>();
        Map<String, String> reason = new HashMap<>();
        for (var e : new TreeMap<>(mm).entrySet()) {
            Metric m = e.getValue();
            BigDecimal avail = m.stock().add(m.onOrder()).subtract(m.demand());
            BigDecimal n = BigDecimal.ZERO;
            if (m.low() != null && avail.compareTo(m.low()) < 0) {
                n = (m.high() != null ? m.high() : m.low()).subtract(avail);
                reason.put(e.getKey(), "LOW");
            } else if (m.low() == null && avail.signum() < 0) {
                n = avail.negate();
                reason.put(e.getKey(), "DEMAND");
            }
            if (n.signum() > 0) need.put(e.getKey(), n);
        }
        if (need.isEmpty()) return List.of();
        Map<String, Item> im = items.map(kind, need.keySet());
        Map<String, Map<String, Object>> last = new HashMap<>();
        stat.lastIn(storeId, kind, need.keySet()).forEach(m -> last.put((String) m.get("code"), m));
        List<SuggestRow> out = new ArrayList<>();
        for (var e : need.entrySet()) {
            Item it = im.get(e.getKey());
            if (it == null || it.status() != 1) continue;
            Metric m = mm.get(e.getKey());
            BigDecimal f = it.packFactor();
            boolean pack = f.compareTo(BigDecimal.ONE) > 0;
            BigDecimal qty = pack ? e.getValue().divide(f, 0, RoundingMode.CEILING) : e.getValue().setScale(it.qtyDecimals(), RoundingMode.CEILING);
            BigDecimal base = pack ? qty.multiply(f) : qty;
            Map<String, Object> li = last.get(e.getKey());
            BigDecimal cost = li == null ? null : num(li.get("cost"));
            out.add(new SuggestRow(it.code(), it.name(), it.nameEn(), it.spec(), it.manufacturer(), it.unit(), it.packUnit(), it.packQty(),
                    m.stock(), m.onOrder(), m.demand(), m.low(), m.high(), pack ? "PACK" : "BASE", qty, base,
                    cost == null ? null : cost.multiply(pack ? f : BigDecimal.ONE).setScale(4, RoundingMode.HALF_UP),
                    li == null || li.get("supplier") == null ? null : ((Number) li.get("supplier")).longValue(),
                    li == null ? null : (String) li.get("supplier_name"), reason.get(e.getKey())));
        }
        return out;
    }

    // ---------------------------------------------------------------- 计划

    public record PlanLine(String itemCode, String unitType, BigDecimal qty, BigDecimal estPrice, Long supplierId, String remark) {}
    public record PlanForm(Long storeId, String itemKind, String remark, List<PlanLine> lines) {}

    public record PlanVO(Long id, String planNo, Long storeId, String storeName, String itemKind, String status, Integer itemCount, BigDecimal estAmount,
                         String remark, Long makerId, String makerName, LocalDateTime createdAt, LocalDateTime submittedAt, String reviewerName,
                         LocalDateTime reviewedAt, String rejectReason, String cancelReason, String closedName, LocalDateTime closedAt, String closeReason,
                         boolean mine, Integer version) {}

    /** receivedQty：已审核入库；inProgressQty：入库单未审核；均为最小单位。 */
    public record PlanLineVO(Long id, Integer lineNo, String itemCode, String itemName, String itemNameEn, String spec, String manufacturer, String unit,
                             String packUnit, BigDecimal packQty, String unitType, BigDecimal qty, BigDecimal baseQty, BigDecimal estPrice,
                             BigDecimal estAmount, Long supplierId, String supplierName, BigDecimal stockQty, BigDecimal onOrderQty, BigDecimal demandQty,
                             BigDecimal lowLimit, BigDecimal highLimit, BigDecimal receivedQty, BigDecimal inProgressQty, String remark) {}

    public record InDocRef(Long id, String docNo, String status, String supplierName, LocalDateTime createdAt, LocalDateTime reviewedAt) {}
    public record PlanDetail(PlanVO plan, List<PlanLineVO> lines, List<InDocRef> inDocs) {}

    public PageResult<PlanVO> page(PageQuery q, Long storeId, String kind, String status, String keyword, LocalDate from, LocalDate to) {
        access.require(storeId);
        var w = new LambdaQueryWrapper<Plan>().eq(Plan::getStoreId, storeId).eq(kind != null && !kind.isBlank(), Plan::getItemKind, kind)
                .ge(from != null, Plan::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, Plan::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .likeRight(keyword != null && !keyword.isBlank(), Plan::getPlanNo, keyword == null ? null : keyword.trim())
                .orderByDesc(Plan::getCreatedAt).orderByDesc(Plan::getId);
        if (status != null && !status.isBlank()) w.in(Plan::getStatus, Arrays.asList(status.split(",")));
        return PageResult.of(plans.selectPage(q.toPage(), w), this::toVO);
    }

    public PlanDetail detail(Long id) {
        return detail(load(id));
    }

    @Transactional
    public PlanDetail create(PlanForm f) {
        access.require(f.storeId(), f.itemKind());
        Plan p = new Plan();
        p.setPlanNo(seq.next("STO_PLAN_NO"));
        p.setStoreId(f.storeId());
        p.setItemKind(f.itemKind());
        p.setStatus(Plan.DRAFT);
        p.setItemCount(0);
        p.setEstAmount(BigDecimal.ZERO);
        p.setRemark(SupplierService.trim(f.remark(), 200));
        stampMaker(p);
        plans.insert(p);
        writeLines(p, f.lines());
        return detail(plans.selectById(p.getId()));
    }

    @Transactional
    public PlanDetail update(Long id, PlanForm f) {
        Plan p = load(id);
        requireStatus(p, Plan.DRAFT);
        if (!p.getStoreId().equals(f.storeId()) || !p.getItemKind().equals(f.itemKind())) throw new BizException("store.storeChangeNotAllowed");
        p.setRemark(SupplierService.trim(f.remark(), 200));
        stampMaker(p);
        save(p);
        planItems.delete(new LambdaQueryWrapper<PlanItem>().eq(PlanItem::getPlanId, id));
        writeLines(plans.selectById(id), f.lines());
        return detail(plans.selectById(id));
    }

    private void writeLines(Plan p, List<PlanLine> input) {
        List<PlanLine> rows = input == null ? List.of() : input.stream().filter(Objects::nonNull).toList();
        if (rows.isEmpty()) throw new BizException("store.linesRequired");
        if (rows.size() > MAX_LINES) throw new BizException("store.tooManyLines", MAX_LINES);
        Map<String, Item> im = items.map(p.getItemKind(), rows.stream().map(PlanLine::itemCode).filter(Objects::nonNull).distinct().toList());
        Map<String, Metric> mm = metrics(p.getStoreId(), p.getItemKind());
        Map<Long, Supplier> sm = new HashMap<>();
        Set<String> seen = new HashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        int no = 0;
        for (PlanLine l : rows) {
            Item it = l.itemCode() == null ? null : im.get(l.itemCode());
            if (it == null) throw new BizException("catalog.codeNotFound", l.itemCode());
            if (it.status() != 1) throw new BizException("store.itemDisabled", it.name());
            if (!seen.add(it.code())) throw new BizException("store.duplicateItem", it.name());
            if (l.qty() == null || l.qty().signum() <= 0) throw new BizException("store.qtyPositiveOf", it.name());
            String unitType = "PACK".equals(l.unitType()) ? "PACK" : "BASE";
            BigDecimal base = l.qty().multiply("PACK".equals(unitType) ? it.packFactor() : BigDecimal.ONE);
            if (base.stripTrailingZeros().scale() > it.qtyDecimals()) throw new BizException("store.qtyPrecision", it.name(), it.qtyDecimals());
            if (l.estPrice() != null && l.estPrice().signum() < 0) throw new BizException("store.costPositive", it.name());
            PlanItem r = new PlanItem();
            r.setPlanId(p.getId());
            r.setLineNo(++no);
            r.setItemCode(it.code());
            r.setItemName(it.name());
            r.setSpec(it.spec());
            r.setManufacturer(it.manufacturer());
            r.setUnit(it.unit());
            r.setPackUnit(it.packUnit());
            r.setPackQty(it.packQty());
            r.setUnitType(unitType);
            r.setQty(l.qty());
            r.setBaseQty(base);
            r.setEstPrice(l.estPrice());
            r.setEstAmount(l.estPrice() == null ? null : l.qty().multiply(l.estPrice()).setScale(2, RoundingMode.HALF_UP));
            if (l.supplierId() != null) {
                Supplier s = sm.computeIfAbsent(l.supplierId(), suppliers::get);
                if (!StoreEntities.BOTH.equals(s.getKind()) && !s.getKind().equals(p.getItemKind())) throw new BizException("store.supplierKindMismatch", s.getName());
                r.setSupplierId(s.getId());
                r.setSupplierName(s.getName());
            }
            Metric m = mm.get(it.code());
            if (m != null) {
                r.setStockQty(m.stock()); r.setOnOrderQty(m.onOrder()); r.setDemandQty(m.demand()); r.setLowLimit(m.low()); r.setHighLimit(m.high());
            }
            r.setRemark(SupplierService.trim(l.remark(), 200));
            planItems.insert(r);
            if (r.getEstAmount() != null) total = total.add(r.getEstAmount());
        }
        Plan cur = plans.selectById(p.getId());
        cur.setItemCount(rows.size());
        cur.setEstAmount(total);
        save(cur);
    }

    @Transactional
    public PlanDetail submit(Long id) {
        Plan p = load(id);
        requireStatus(p, Plan.DRAFT);
        p.setStatus(Plan.SUBMITTED);
        p.setSubmittedAt(LocalDateTime.now());
        save(p);
        return detail(plans.selectById(id));
    }

    @Transactional
    public PlanDetail withdraw(Long id) {
        Plan p = load(id);
        requireStatus(p, Plan.SUBMITTED);
        if (!Objects.equals(p.getMakerId(), CurrentUser.get().userId())) throw new BizException(HttpStatus.FORBIDDEN, "store.onlyMakerWithdraw");
        p.setStatus(Plan.DRAFT);
        p.setSubmittedAt(null);
        save(p);
        return detail(plans.selectById(id));
    }

    @Transactional
    public PlanDetail reject(Long id, String reason) {
        Plan p = load(id);
        requireStatus(p, Plan.SUBMITTED);
        requireNotMaker(p);
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.rejectReasonRequired");
        p.setStatus(Plan.DRAFT);
        p.setSubmittedAt(null);
        p.setRejectReason(r);
        save(p);
        return detail(plans.selectById(id));
    }

    @Transactional
    public PlanDetail cancel(Long id, String reason) {
        Plan p = load(id);
        requireStatus(p, Plan.DRAFT);
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.cancelReasonRequired");
        p.setStatus(Plan.CANCELLED);
        p.setCancelReason(r);
        save(p);
        return detail(plans.selectById(id));
    }

    @Transactional
    public PlanDetail review(Long id) {
        Plan p = load(id);
        requireStatus(p, Plan.SUBMITTED);
        requireNotMaker(p);
        var u = CurrentUser.get();
        p.setStatus(Plan.REVIEWED);
        p.setReviewerId(u.userId());
        p.setReviewerName(u.displayName());
        p.setReviewedAt(LocalDateTime.now());
        p.setRejectReason(null);
        save(p);
        return detail(plans.selectById(id));
    }

    /** 采购中的计划不再采购（部分到货也可以关闭）。 */
    @Transactional
    public PlanDetail close(Long id, String reason) {
        Plan p = load(id);
        requireStatus(p, Plan.REVIEWED);
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.closeReasonRequired");
        p.setStatus(Plan.CLOSED);
        p.setClosedName(CurrentUser.get().displayName());
        p.setClosedAt(LocalDateTime.now());
        p.setCloseReason(r);
        save(p);
        return detail(plans.selectById(id));
    }

    // ---------------------------------------------------------------- 入库单引用

    /** 入库单引用计划时校验：计划已审核（采购中）、同一库房同一类物资。 */
    Plan requireForIn(Long planId, Long storeId, String kind) {
        Plan p = planId == null ? null : plans.selectById(planId);
        if (p == null) throw BizException.notFound("purchasePlan");
        if (!Plan.REVIEWED.equals(p.getStatus())) throw new BizException("store.planNotOpen", p.getPlanNo());
        if (!p.getStoreId().equals(storeId) || !p.getItemKind().equals(kind)) throw new BizException("store.planStoreMismatch", p.getPlanNo());
        return p;
    }

    /** 引用计划的入库单审核后：各品种到货数量都不少于计划数量时计划自动"已到齐"。 */
    void refresh(Long planId) {
        Plan p = planId == null ? null : plans.selectById(planId);
        if (p == null || !Plan.REVIEWED.equals(p.getStatus())) return;
        Map<String, BigDecimal> got = new HashMap<>();
        stat.planIn(List.of(planId), List.of(Doc.REVIEWED)).forEach(m -> got.merge((String) m.get("code"), num(m.get("qty")), BigDecimal::add));
        boolean done = items(planId).stream().allMatch(r -> got.getOrDefault(r.getItemCode(), BigDecimal.ZERO).compareTo(r.getBaseQty()) >= 0);
        if (!done) return;
        p.setStatus(Plan.DONE);
        save(p);
    }

    String planNo(Long planId) {
        Plan p = planId == null ? null : plans.selectById(planId);
        return p == null ? null : p.getPlanNo();
    }

    /** 批量取计划号（入库单列表用）。 */
    Map<Long, String> planNos(Collection<Long> planIds) {
        List<Long> ids = planIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        Map<Long, String> m = new HashMap<>();
        plans.selectList(new LambdaQueryWrapper<Plan>().in(Plan::getId, ids).select(Plan::getId, Plan::getPlanNo)).forEach(p -> m.put(p.getId(), p.getPlanNo()));
        return m;
    }

    // ---------------------------------------------------------------- 工具

    private Plan load(Long id) {
        Plan p = id == null ? null : plans.selectById(id);
        if (p == null) throw BizException.notFound("purchasePlan");
        access.require(p.getStoreId(), p.getItemKind());
        return p;
    }

    private List<PlanItem> items(Long planId) {
        return planItems.selectList(new LambdaQueryWrapper<PlanItem>().eq(PlanItem::getPlanId, planId).orderByAsc(PlanItem::getLineNo));
    }

    private PlanDetail detail(Plan p) {
        Map<String, BigDecimal> got = new HashMap<>(), wip = new HashMap<>();
        stat.planIn(List.of(p.getId()), List.of(Doc.REVIEWED)).forEach(m -> got.merge((String) m.get("code"), num(m.get("qty")), BigDecimal::add));
        stat.planIn(List.of(p.getId()), List.of(Doc.DRAFT, Doc.SUBMITTED)).forEach(m -> wip.merge((String) m.get("code"), num(m.get("qty")), BigDecimal::add));
        List<PlanItem> rows = items(p.getId());
        Map<String, Item> im = items.map(p.getItemKind(), rows.stream().map(PlanItem::getItemCode).toList());
        List<PlanLineVO> out = rows.stream().map(r -> new PlanLineVO(r.getId(), r.getLineNo(), r.getItemCode(), r.getItemName(),
                im.get(r.getItemCode()) == null ? null : im.get(r.getItemCode()).nameEn(), r.getSpec(), r.getManufacturer(), r.getUnit(), r.getPackUnit(),
                r.getPackQty(), r.getUnitType(), r.getQty(), r.getBaseQty(), r.getEstPrice(), r.getEstAmount(), r.getSupplierId(), r.getSupplierName(),
                r.getStockQty(), r.getOnOrderQty(), r.getDemandQty(), r.getLowLimit(), r.getHighLimit(),
                got.getOrDefault(r.getItemCode(), BigDecimal.ZERO), wip.getOrDefault(r.getItemCode(), BigDecimal.ZERO), r.getRemark())).toList();
        List<InDocRef> refs = docs.selectList(new LambdaQueryWrapper<Doc>().eq(Doc::getPlanId, p.getId()).eq(Doc::getDocType, Doc.IN)
                        .ne(Doc::getStatus, Doc.CANCELLED).orderByAsc(Doc::getCreatedAt)).stream()
                .map(d -> new InDocRef(d.getId(), d.getDocNo(), d.getStatus(), d.getSupplierName(), d.getCreatedAt(), d.getReviewedAt())).toList();
        return new PlanDetail(toVO(p), out, refs);
    }

    private PlanVO toVO(Plan p) {
        Long me = CurrentUser.idOrNull();
        return new PlanVO(p.getId(), p.getPlanNo(), p.getStoreId(), access.deptLabel(p.getStoreId()), p.getItemKind(), p.getStatus(), p.getItemCount(),
                p.getEstAmount(), p.getRemark(), p.getMakerId(), p.getMakerName(), p.getCreatedAt(), p.getSubmittedAt(), p.getReviewerName(),
                p.getReviewedAt(), p.getRejectReason(), p.getCancelReason(), p.getClosedName(), p.getClosedAt(), p.getCloseReason(),
                me != null && me.equals(p.getMakerId()), p.getVersion());
    }

    private static void requireStatus(Plan p, String... st) {
        if (!Arrays.asList(st).contains(p.getStatus())) throw new BizException("store.statusInvalid", p.getPlanNo());
    }

    private static void requireNotMaker(Plan p) {
        if (Objects.equals(p.getMakerId(), CurrentUser.get().userId())) throw new BizException(HttpStatus.FORBIDDEN, "store.reviewerIsMaker");
    }

    private static void stampMaker(Plan p) {
        var u = CurrentUser.get();
        p.setMakerId(u.userId());
        p.setMakerName(u.displayName());
    }

    private void save(Plan p) {
        if (plans.updateById(p) != 1) throw new BizException("error.concurrentUpdate");
    }

    static Map<String, BigDecimal> qtyMap(List<Map<String, Object>> rows) {
        Map<String, BigDecimal> m = new HashMap<>();
        for (Map<String, Object> r : rows) m.merge((String) r.get("code"), num(r.get("qty")), BigDecimal::add);
        return m;
    }

    static BigDecimal num(Object o) {
        if (o == null) return BigDecimal.ZERO;
        if (o instanceof BigDecimal b) return b;
        return new BigDecimal(o.toString());
    }

    private static boolean matches(Item i, String k) {
        return i != null && (has(i.name(), k) || has(i.nameEn(), k) || has(i.pinyin(), k));
    }
    private static boolean has(String s, String k) { return s != null && s.toLowerCase(Locale.ROOT).contains(k); }
}

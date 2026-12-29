package com.his.pharmacy;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.billing.Charge;
import com.his.billing.ChargeService;
import com.his.billing.SettlementService;
import com.his.catalog.CatalogServices;
import com.his.catalog.Drug;
import com.his.clinical.IpDispenseHook;
import com.his.clinical.IpDrugSupply;
import com.his.clinical.IpDrugSupply.DrugNeed;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.ipd.AdmissionService;
import com.his.ipd.AdmissionService.AdmissionVO;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.pharmacy.IpPharmacyEntities.*;
import com.his.pharmacy.PharmacyEntities.Stock;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 住院药房（IPD-09）：病区领药 → 药房汇总发药（扣库存、记药费）→ 病区退药（护士申请、药房确认，回库存、冲药费）。
 * <ul>
 *   <li>领药按执行记录（每次用药）汇总：同一领药单内同一患者同一药品的用量先合计，再向上取整到最小单位。</li>
 *   <li>长期医嘱按天领（DAILY，一般下午领次日），临时医嘱 / "必要时" / 已先执行的立即医嘱随时领（TEMP）。</li>
 *   <li>可退数量 = 已发 − 已退 − 退药中 − 仍需用量（未执行 + 已执行的执行记录合计取整）。</li>
 * </ul>
 */
@Service
public class IpDispenseService implements IpDispenseHook {
    public static final String STOCK_DISPENSE = "IP_DISPENSE", STOCK_RETURN = "IP_RETURN";

    private final IpPharmacyEntities.IpReqMapper reqs;
    private final IpPharmacyEntities.IpReqItemMapper items;
    private final IpPharmacyEntities.IpReqExecMapper links;
    private final IpPharmacyEntities.IpReturnMapper returns;
    private final IpPharmacyEntities.IpReturnItemMapper returnItems;
    private final PharmacyMappers.StockMapper stocks;
    private final IpDrugSupply supply;
    private final AdmissionService admissions;
    private final StockService stock;
    private final ChargeService charges;
    private final CatalogServices.DrugService drugs;
    private final PharmacyAccess access;
    private final DeptService depts;
    private final SeqService seq;

    public IpDispenseService(IpPharmacyEntities.IpReqMapper reqs, IpPharmacyEntities.IpReqItemMapper items, IpPharmacyEntities.IpReqExecMapper links,
                             IpPharmacyEntities.IpReturnMapper returns, IpPharmacyEntities.IpReturnItemMapper returnItems,
                             PharmacyMappers.StockMapper stocks, IpDrugSupply supply, AdmissionService admissions, StockService stock,
                             ChargeService charges, CatalogServices.DrugService drugs, PharmacyAccess access, DeptService depts, SeqService seq) {
        this.reqs = reqs; this.items = items; this.links = links; this.returns = returns; this.returnItems = returnItems; this.stocks = stocks;
        this.supply = supply; this.admissions = admissions; this.stock = stock; this.charges = charges; this.drugs = drugs; this.access = access;
        this.depts = depts; this.seq = seq;
    }

    // ------------------------------------------------------------------ 数据结构

    /** 领药预览 / 明细的一行：一位患者一种药品。 */
    public record ItemVO(Long id, Long admissionId, String bedNo, String patientName, String admissionNo, Long pharmacyId, String pharmacyName, String pharmacyNameEn,
                         String drugCode, String drugName, String drugNameEn, String spec, String unit, BigDecimal needQty, BigDecimal qty,
                         int doseCount, String usage, List<LocalDateTime> planTimes, String status, BigDecimal returnedQty, BigDecimal amount,
                         List<StockService.LotUse> lots) {}

    public record ReqVO(Long id, String reqNo, Long wardId, String wardName, String wardNameEn, Long pharmacyId, String pharmacyName,
                        String pharmacyNameEn, String kind, LocalDate planDate, String status, int itemCount, int patientCount, BigDecimal amount,
                        String submittedName, LocalDateTime submittedAt, String dispensedName, LocalDateTime dispensedAt, String cancelReason, String remark) {}

    /** 发药汇总：按药品合计，带库存与货位。 */
    public record SumRow(String drugCode, String drugName, String drugNameEn, String spec, String unit, BigDecimal qty, int patientCount,
                         BigDecimal stockQty, String location, boolean enough) {}

    public record ReqDetail(ReqVO req, List<ItemVO> items, List<SumRow> summary) {}

    public record SubmitForm(Long wardId, String kind, LocalDate planDate, List<Long> admissionIds, String remark) {}

    /** 可退药品：一条已发药的领药明细。reason：STOPPED 医嘱停止 / 作废，SKIPPED 未执行。 */
    public record ReturnableVO(Long reqItemId, String reqNo, Long admissionId, String bedNo, String patientName, Long pharmacyId, String pharmacyName, String pharmacyNameEn,
                               String drugCode, String drugName, String drugNameEn, String spec, String unit, BigDecimal dispensedQty,
                               BigDecimal returnedQty, BigDecimal pendingQty, BigDecimal returnableQty, String reason, LocalDateTime dispensedAt) {}

    public record ReturnLine(Long reqItemId, BigDecimal qty, String reason) {}
    public record ReturnForm(Long wardId, List<ReturnLine> lines, String remark) {}

    public record ReturnItemVO(Long id, Long reqItemId, Long admissionId, String bedNo, String patientName, String drugCode, String drugName,
                               String drugNameEn, String spec, String unit, BigDecimal qty, String reason, BigDecimal amount,
                               List<StockService.LotUse> lots) {}
    public record ReturnVO(Long id, String returnNo, Long wardId, String wardName, String wardNameEn, Long pharmacyId, String pharmacyName,
                           String pharmacyNameEn, String status, int itemCount, BigDecimal amount, String submittedName, LocalDateTime submittedAt,
                           String confirmedName, LocalDateTime confirmedAt, String rejectReason, String remark) {}
    public record ReturnDetail(ReturnVO ret, List<ReturnItemVO> items) {}

    // ------------------------------------------------------------------ 执行记录的领药状态（医嘱模块执行前校验）

    @Override
    public Map<Long, String> states(Collection<Long> execIds) {
        if (execIds == null || execIds.isEmpty()) return Map.of();
        List<IpReqExec> ls = links.selectList(new LambdaQueryWrapper<IpReqExec>().in(IpReqExec::getExecId, execIds).eq(IpReqExec::getStatus, IpReqExec.ACTIVE));
        if (ls.isEmpty()) return Map.of();
        Map<Long, IpReqItem> im = items.selectByIds(ls.stream().map(IpReqExec::getReqItemId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(IpReqItem::getId, Function.identity()));
        Map<Long, String> out = new HashMap<>();
        // 中药一次用药有多味药：全部已发才算已发
        Map<Long, List<IpReqExec>> byExec = ls.stream().collect(Collectors.groupingBy(IpReqExec::getExecId));
        byExec.forEach((execId, list) -> {
            boolean all = list.stream().allMatch(l -> { IpReqItem i = im.get(l.getReqItemId()); return i != null && IpReqItem.DISPENSED.equals(i.getStatus()); });
            out.put(execId, all ? DISPENSED : REQUESTED);
        });
        return out;
    }

    // ------------------------------------------------------------------ 病区：领药

    /** 待领药预览（不保存）：按药房、患者、药品合计并取整。 */
    public List<ItemVO> preview(Long wardId, String kind, LocalDate planDate) {
        admissions.checkWardAccess(wardId);
        return toPreview(open(wardId, kind, planDate));
    }

    /** 提交领药：每个药房一张领药单。admissionIds 为空 = 全部患者。 */
    @Transactional
    public List<ReqVO> submit(SubmitForm f) {
        if (f == null || f.wardId() == null) throw new BizException("ipr.wardRequired");
        admissions.checkWardAccess(f.wardId());
        String kind = kind(f.kind());
        LocalDate date = IpReq.DAILY.equals(kind) ? planDate(f.planDate()) : null;
        List<DrugNeed> needs = open(f.wardId(), kind, date);
        if (f.admissionIds() != null && !f.admissionIds().isEmpty()) {
            Set<Long> keep = new HashSet<>(f.admissionIds());
            needs = needs.stream().filter(n -> keep.contains(n.admissionId())).toList();
        }
        if (needs.isEmpty()) throw new BizException("ipr.nothing");
        SessionUser u = CurrentUser.get();
        LocalDateTime now = LocalDateTime.now();
        Map<String, Drug> dm = drugMap(needs);
        List<ReqVO> out = new ArrayList<>();
        Map<Long, List<DrugNeed>> byPharmacy = needs.stream().collect(Collectors.groupingBy(DrugNeed::pharmacyId, LinkedHashMap::new, Collectors.toList()));
        for (var e : byPharmacy.entrySet()) {
            IpReq r = new IpReq();
            r.setId(IdWorker.getId());
            r.setReqNo(seq.next("IP_DRUG_REQ"));
            r.setWardId(f.wardId());
            r.setPharmacyId(e.getKey());
            r.setKind(kind);
            r.setPlanDate(date);
            r.setStatus(IpReq.SUBMITTED);
            r.setSubmittedBy(u.staffId());
            r.setSubmittedName(u.displayName());
            r.setSubmittedAt(now);
            r.setRemark(trim(f.remark(), 200));
            Map<String, List<DrugNeed>> byItem = e.getValue().stream()
                    .collect(Collectors.groupingBy(n -> n.admissionId() + "|" + n.drugCode(), LinkedHashMap::new, Collectors.toList()));
            for (List<DrugNeed> ns : byItem.values()) {
                DrugNeed n0 = ns.getFirst();
                IpReqItem it = new IpReqItem();
                it.setId(IdWorker.getId());
                it.setReqId(r.getId());
                it.setAdmissionId(n0.admissionId());
                it.setPatientId(n0.patientId());
                it.setDrugCode(n0.drugCode());
                it.setDrugName(n0.drugName());
                it.setSpec(n0.spec());
                it.setUnit(n0.unit());
                BigDecimal need = sum(ns);
                it.setNeedQty(need);
                it.setQty(round(need, dm.get(n0.drugCode())));
                it.setDoseCount((int) ns.stream().map(DrugNeed::execId).distinct().count());
                it.setStatus(IpReqItem.PENDING);
                it.setReturnedQty(BigDecimal.ZERO);
                items.insert(it);
                for (DrugNeed n : ns) {
                    IpReqExec l = new IpReqExec();
                    l.setReqId(r.getId());
                    l.setReqItemId(it.getId());
                    l.setExecId(n.execId());
                    l.setOrderId(n.orderId());
                    l.setNeedQty(n.needQty());
                    l.setStatus(IpReqExec.ACTIVE);
                    links.insert(l);
                }
            }
            r.setItemCount(byItem.size());
            r.setPatientCount((int) e.getValue().stream().map(DrugNeed::admissionId).distinct().count());
            reqs.insert(r);
            out.add(toVO(r));
        }
        return out;
    }

    /** 病区领药记录。 */
    public List<ReqVO> wardReqs(Long wardId, LocalDate from, LocalDate to, String status) {
        admissions.checkWardAccess(wardId);
        return reqList(new LambdaQueryWrapper<IpReq>().eq(IpReq::getWardId, wardId), from, to, status);
    }

    /** 撤销待发药的领药单，执行记录可重新领。 */
    @Transactional
    public ReqVO cancel(Long id, String reason) {
        IpReq r = req(id);
        admissions.checkWardAccess(r.getWardId());
        String rs = trim(reason, 200);
        if (rs == null) throw new BizException("ipr.reasonRequired");
        if (reqs.transit(id, IpReq.SUBMITTED, IpReq.CANCELLED) != 1) throw new BizException("ipr.notPending");
        IpReq x = req(id);
        x.setCancelReason(rs);
        reqs.updateById(x);
        for (IpReqItem it : itemsOf(id)) {
            it.setStatus(IpReqItem.CANCELLED);
            items.updateById(it);
            release(it.getId(), null);
        }
        return toVO(req(id));
    }

    // ------------------------------------------------------------------ 药房：发药

    /** 药房的领药单（待发 / 已发）。 */
    public List<ReqVO> pharmacyReqs(Long pharmacyId, LocalDate from, LocalDate to, String status) {
        access.require(pharmacyId);
        return reqList(new LambdaQueryWrapper<IpReq>().eq(IpReq::getPharmacyId, pharmacyId), from, to, status);
    }

    /** 领药单明细：按患者的明细 + 按药品的汇总（带库存、货位）。病区护士和药房都可看。 */
    public ReqDetail detail(Long id) {
        IpReq r = req(id);
        checkReqAccess(r);
        List<IpReqItem> list = itemsOf(id);
        List<ItemVO> vos = itemVOs(list, r);
        Map<String, Stock> st = stocks.selectList(new LambdaQueryWrapper<Stock>().eq(Stock::getPharmacyId, r.getPharmacyId())
                .in(!list.isEmpty(), Stock::getDrugCode, list.stream().map(IpReqItem::getDrugCode).collect(Collectors.toSet())))
                .stream().collect(Collectors.toMap(Stock::getDrugCode, Function.identity(), (a, b) -> a));
        Map<String, List<ItemVO>> byDrug = vos.stream().filter(v -> !IpReqItem.CANCELLED.equals(v.status()))
                .collect(Collectors.groupingBy(ItemVO::drugCode, LinkedHashMap::new, Collectors.toList()));
        List<SumRow> sum = new ArrayList<>();
        byDrug.forEach((code, vs) -> {
            ItemVO v = vs.getFirst();
            BigDecimal q = vs.stream().map(ItemVO::qty).reduce(BigDecimal.ZERO, BigDecimal::add);
            Stock s = st.get(code);
            BigDecimal sq = s == null ? BigDecimal.ZERO : s.getQty();
            sum.add(new SumRow(code, v.drugName(), v.drugNameEn(), v.spec(), v.unit(), q, (int) vs.stream().map(ItemVO::admissionId).distinct().count(),
                    sq, s == null ? null : s.getLocation(), IpReq.DISPENSED.equals(r.getStatus()) || sq.compareTo(q) >= 0));
        });
        sum.sort(Comparator.comparing(SumRow::drugCode));
        return new ReqDetail(toVO(r), vos, sum);
    }

    /**
     * 发药：按执行记录的当前状态重算数量（停止 / 作废 / 未执行的不再发），扣库存、记药费。shortItemIds：缺药不发的明细，执行记录释放可重新领。
     */
    @Transactional
    public ReqDetail dispense(Long id, List<Long> shortItemIds) {
        IpReq r = req(id);
        access.require(r.getPharmacyId());
        if (reqs.transit(id, IpReq.SUBMITTED, IpReq.DISPENSED) != 1) throw new BizException("ipr.notPending");
        Set<Long> shorts = shortItemIds == null ? Set.of() : new HashSet<>(shortItemIds);
        List<IpReqItem> list = itemsOf(id);
        List<IpReqExec> ls = links.selectList(new LambdaQueryWrapper<IpReqExec>().eq(IpReqExec::getReqId, id).eq(IpReqExec::getStatus, IpReqExec.ACTIVE));
        Map<Long, DrugNeed> live = liveNeeds(ls);
        Map<Long, List<IpReqExec>> byItem = ls.stream().collect(Collectors.groupingBy(IpReqExec::getReqItemId));
        Map<String, Drug> dm = drugs.mapByCodes(list.stream().map(IpReqItem::getDrugCode).distinct().toList());
        Map<Long, AdmissionVO> am = admissions.views(list.stream().map(IpReqItem::getAdmissionId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(AdmissionVO::id, Function.identity()));
        SessionUser u = CurrentUser.get();
        BigDecimal amount = BigDecimal.ZERO;
        int dispensed = 0;
        for (IpReqItem it : list) {
            if (!IpReqItem.PENDING.equals(it.getStatus())) continue;
            List<IpReqExec> mine = byItem.getOrDefault(it.getId(), List.of());
            List<IpReqExec> still = mine.stream().filter(l -> live.containsKey(l.getId())).toList();
            mine.stream().filter(l -> !live.containsKey(l.getId())).forEach(this::releaseLink);
            AdmissionVO a = am.get(it.getAdmissionId());
            if (still.isEmpty() || a == null || !AdmissionService.ACTIVE.contains(a.status())) {
                it.setStatus(IpReqItem.CANCELLED);
                items.updateById(it);
                still.forEach(this::releaseLink);
                continue;
            }
            BigDecimal need = still.stream().map(IpReqExec::getNeedQty).reduce(BigDecimal.ZERO, BigDecimal::add);
            it.setNeedQty(need);
            it.setQty(round(need, dm.get(it.getDrugCode())));
            it.setDoseCount((int) still.stream().map(IpReqExec::getExecId).distinct().count());
            if (shorts.contains(it.getId())) {
                it.setStatus(IpReqItem.SHORT);
                items.updateById(it);
                still.forEach(this::releaseLink);
                continue;
            }
            stock.dispense(r.getPharmacyId(), it.getDrugCode(), it.getQty(), STOCK_DISPENSE, "IP_REQ", r.getId(), r.getReqNo(), a.bedNo() + " " + a.patientName(), it.getId());
            List<Charge> cs = charges.create(it.getPatientId(), it.getAdmissionId(), List.of(new SettlementService.ChargeLine("DRUG", it.getDrugCode(), it.getQty(),
                    a.deptId(), r.getPharmacyId(), a.doctorId(), ChargeService.SOURCE_IPR, r.getId(), it.getId())));
            it.setChargeId(cs.getFirst().getId());
            it.setStatus(IpReqItem.DISPENSED);
            items.updateById(it);
            amount = amount.add(cs.getFirst().getAmount());
            dispensed++;
        }
        IpReq x = req(id);
        if (dispensed == 0 && list.stream().noneMatch(i -> IpReqItem.SHORT.equals(i.getStatus()) || IpReqItem.DISPENSED.equals(i.getStatus())))
            throw new BizException("ipr.nothingToDispense");
        x.setAmount(amount);
        x.setDispensedBy(u.staffId());
        x.setDispensedName(u.displayName());
        x.setDispensedAt(LocalDateTime.now());
        reqs.updateById(x);
        return detail(id);
    }

    // ------------------------------------------------------------------ 病区：退药

    /** 病区可退的已发药品。 */
    public List<ReturnableVO> returnable(Long wardId) {
        admissions.checkWardAccess(wardId);
        List<IpReq> rs = reqs.selectList(new LambdaQueryWrapper<IpReq>().eq(IpReq::getWardId, wardId).eq(IpReq::getStatus, IpReq.DISPENSED)
                .ge(IpReq::getDispensedAt, LocalDateTime.now().minusDays(90)));
        if (rs.isEmpty()) return List.of();
        Map<Long, IpReq> rm = rs.stream().collect(Collectors.toMap(IpReq::getId, Function.identity()));
        List<IpReqItem> list = items.selectList(new LambdaQueryWrapper<IpReqItem>().in(IpReqItem::getReqId, rm.keySet()).eq(IpReqItem::getStatus, IpReqItem.DISPENSED));
        Map<Long, Calc> calc = calc(list);
        Map<Long, AdmissionVO> am = admissionMap(list.stream().map(IpReqItem::getAdmissionId).collect(Collectors.toSet()));
        Map<String, Drug> dm = drugs.mapByCodes(list.stream().map(IpReqItem::getDrugCode).distinct().toList());
        List<ReturnableVO> out = new ArrayList<>();
        for (IpReqItem it : list) {
            Calc c = calc.get(it.getId());
            AdmissionVO a = am.get(it.getAdmissionId());
            if (c == null || c.returnable.signum() <= 0 || a == null || !AdmissionService.ACTIVE.contains(a.status())) continue;
            IpReq r = rm.get(it.getReqId());
            Drug d = dm.get(it.getDrugCode());
            out.add(new ReturnableVO(it.getId(), r.getReqNo(), it.getAdmissionId(), a.bedNo(), a.patientName(), r.getPharmacyId(), access.name(r.getPharmacyId()), nameEn(r.getPharmacyId()),
                    it.getDrugCode(), it.getDrugName(), d == null ? null : d.getNameEn(), it.getSpec(), it.getUnit(), it.getQty(), it.getReturnedQty(),
                    c.pending, c.returnable, c.reason, r.getDispensedAt()));
        }
        out.sort(Comparator.comparing((ReturnableVO v) -> v.bedNo() == null ? "~" : String.format("%6s", v.bedNo())).thenComparing(ReturnableVO::drugCode));
        return out;
    }

    // ------------------------------------------------------------------ 转出 / 出院核对（PharmacyAdmissionHook）

    /** 某患者未发药的领药明细（领药单待发药）。 */
    List<IpReqItem> pendingItems(Long admissionId) {
        return items.selectList(new LambdaQueryWrapper<IpReqItem>().eq(IpReqItem::getAdmissionId, admissionId).eq(IpReqItem::getStatus, IpReqItem.PENDING));
    }

    /** 某患者在退药单中待药房确认的明细。 */
    List<IpReturnItem> pendingReturnItems(Long admissionId) {
        List<IpReturnItem> list = returnItems.selectList(new LambdaQueryWrapper<IpReturnItem>().eq(IpReturnItem::getAdmissionId, admissionId));
        if (list.isEmpty()) return list;
        Set<Long> open = returns.selectByIds(list.stream().map(IpReturnItem::getReturnId).distinct().toList()).stream()
                .filter(r -> IpReturn.SUBMITTED.equals(r.getStatus())).map(IpReturn::getId).collect(Collectors.toSet());
        return list.stream().filter(i -> open.contains(i.getReturnId())).toList();
    }

    /** 某患者可退而未退的药品：明细 → 可退数量。 */
    Map<IpReqItem, BigDecimal> returnableOf(Long admissionId) {
        List<IpReqItem> list = items.selectList(new LambdaQueryWrapper<IpReqItem>().eq(IpReqItem::getAdmissionId, admissionId)
                .eq(IpReqItem::getStatus, IpReqItem.DISPENSED));
        Map<Long, Calc> calc = calc(list);
        Map<IpReqItem, BigDecimal> out = new LinkedHashMap<>();
        for (IpReqItem it : list) {
            Calc c = calc.get(it.getId());
            if (c != null && c.returnable.signum() > 0) out.put(it, c.returnable);
        }
        return out;
    }

    /** 提交退药：每个药房一张退药单，数量不能超过可退数量。 */
    @Transactional
    public List<ReturnVO> submitReturn(ReturnForm f) {
        if (f == null || f.wardId() == null) throw new BizException("ipr.wardRequired");
        admissions.checkWardAccess(f.wardId());
        List<ReturnLine> lines = f.lines() == null ? List.of() : f.lines().stream().filter(l -> l != null && l.reqItemId() != null).toList();
        if (lines.isEmpty()) throw new BizException("ipr.returnEmpty");
        Map<Long, IpReqItem> im = items.selectByIds(lines.stream().map(ReturnLine::reqItemId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(IpReqItem::getId, Function.identity()));
        Map<Long, Calc> calc = calc(new ArrayList<>(im.values()));
        Map<Long, IpReq> rm = reqs.selectByIds(im.values().stream().map(IpReqItem::getReqId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(IpReq::getId, Function.identity()));
        Map<Long, List<ReturnLine>> byPharmacy = new LinkedHashMap<>();
        for (ReturnLine l : lines) {
            IpReqItem it = im.get(l.reqItemId());
            IpReq r = it == null ? null : rm.get(it.getReqId());
            if (r == null || !f.wardId().equals(r.getWardId()) || !IpReqItem.DISPENSED.equals(it.getStatus())) throw BizException.notFound("reqItem");
            Calc c = calc.get(it.getId());
            if (l.qty() == null || l.qty().signum() <= 0) throw new BizException("error.validation", "qty");
            if (c == null || l.qty().compareTo(c.returnable) > 0)
                throw new BizException("ipr.returnTooMany", it.getDrugName(), fmt(c == null ? BigDecimal.ZERO : c.returnable), it.getUnit());
            byPharmacy.computeIfAbsent(r.getPharmacyId(), k -> new ArrayList<>()).add(l);
        }
        SessionUser u = CurrentUser.get();
        LocalDateTime now = LocalDateTime.now();
        List<ReturnVO> out = new ArrayList<>();
        for (var e : byPharmacy.entrySet()) {
            IpReturn ret = new IpReturn();
            ret.setId(IdWorker.getId());
            ret.setReturnNo(seq.next("IP_DRUG_RET"));
            ret.setWardId(f.wardId());
            ret.setPharmacyId(e.getKey());
            ret.setStatus(IpReturn.SUBMITTED);
            ret.setItemCount(e.getValue().size());
            ret.setSubmittedBy(u.staffId());
            ret.setSubmittedName(u.displayName());
            ret.setSubmittedAt(now);
            ret.setRemark(trim(f.remark(), 200));
            BigDecimal amount = BigDecimal.ZERO;
            for (ReturnLine l : e.getValue()) {
                IpReqItem it = im.get(l.reqItemId());
                IpReturnItem ri = new IpReturnItem();
                ri.setReturnId(ret.getId());
                ri.setReqItemId(it.getId());
                ri.setAdmissionId(it.getAdmissionId());
                ri.setPatientId(it.getPatientId());
                ri.setDrugCode(it.getDrugCode());
                ri.setDrugName(it.getDrugName());
                ri.setSpec(it.getSpec());
                ri.setUnit(it.getUnit());
                ri.setQty(l.qty());
                ri.setReason(trim(l.reason(), 200));
                returnItems.insert(ri);
                amount = amount.add(unitPrice(it).multiply(l.qty()).setScale(2, RoundingMode.HALF_UP));
            }
            ret.setAmount(amount);
            returns.insert(ret);
            out.add(toVO(ret));
        }
        return out;
    }

    public List<ReturnVO> wardReturns(Long wardId, LocalDate from, LocalDate to, String status) {
        admissions.checkWardAccess(wardId);
        return returnList(new LambdaQueryWrapper<IpReturn>().eq(IpReturn::getWardId, wardId), from, to, status);
    }

    @Transactional
    public ReturnVO cancelReturn(Long id) {
        IpReturn r = ret(id);
        admissions.checkWardAccess(r.getWardId());
        if (returns.transit(id, IpReturn.SUBMITTED, IpReturn.CANCELLED) != 1) throw new BizException("ipr.returnNotPending");
        return toVO(ret(id));
    }

    // ------------------------------------------------------------------ 药房：退药确认

    public List<ReturnVO> pharmacyReturns(Long pharmacyId, LocalDate from, LocalDate to, String status) {
        access.require(pharmacyId);
        return returnList(new LambdaQueryWrapper<IpReturn>().eq(IpReturn::getPharmacyId, pharmacyId), from, to, status);
    }

    public ReturnDetail returnDetail(Long id) {
        IpReturn r = ret(id);
        if (!access.allowed(r.getPharmacyId())) admissions.checkWardAccess(r.getWardId());
        List<IpReturnItem> list = returnItems.selectList(new LambdaQueryWrapper<IpReturnItem>().eq(IpReturnItem::getReturnId, id).orderByAsc(IpReturnItem::getId));
        Map<Long, AdmissionVO> am = admissionMap(list.stream().map(IpReturnItem::getAdmissionId).collect(Collectors.toSet()));
        Map<Long, IpReqItem> im = list.isEmpty() ? Map.of() : items.selectByIds(list.stream().map(IpReturnItem::getReqItemId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(IpReqItem::getId, Function.identity()));
        Map<String, Drug> dm = drugs.mapByCodes(list.stream().map(IpReturnItem::getDrugCode).distinct().toList());
        Map<Long, List<StockService.LotUse>> uses = stock.lotUses(list.stream().map(IpReturnItem::getReqItemId).toList());
        List<ReturnItemVO> vos = list.stream().map(i -> {
            AdmissionVO a = am.get(i.getAdmissionId());
            IpReqItem it = im.get(i.getReqItemId());
            Drug d = dm.get(i.getDrugCode());
            return new ReturnItemVO(i.getId(), i.getReqItemId(), i.getAdmissionId(), a == null ? null : a.bedNo(), a == null ? null : a.patientName(),
                    i.getDrugCode(), i.getDrugName(), d == null ? null : d.getNameEn(), i.getSpec(), i.getUnit(), i.getQty(), i.getReason(),
                    it == null ? null : unitPrice(it).multiply(i.getQty()).setScale(2, RoundingMode.HALF_UP),
                    uses.getOrDefault(i.getReqItemId(), List.of()));
        }).sorted(Comparator.comparing((ReturnItemVO v) -> v.bedNo() == null ? "~" : String.format("%6s", v.bedNo()))).toList();
        return new ReturnDetail(toVO(r), vos);
    }

    /** 确认退药（收到实物）：回库存、按明细冲减药费，释放已不需要的执行记录。 */
    @Transactional
    public ReturnDetail confirmReturn(Long id) {
        IpReturn r = ret(id);
        access.require(r.getPharmacyId());
        if (returns.transit(id, IpReturn.SUBMITTED, IpReturn.CONFIRMED) != 1) throw new BizException("ipr.returnNotPending");
        SessionUser u = CurrentUser.get();
        BigDecimal amount = BigDecimal.ZERO;
        for (IpReturnItem ri : returnItems.selectList(new LambdaQueryWrapper<IpReturnItem>().eq(IpReturnItem::getReturnId, id))) {
            IpReqItem it = items.selectById(ri.getReqItemId());
            stock.giveBack(r.getPharmacyId(), ri.getDrugCode(), ri.getQty(), STOCK_RETURN, "IP_RETURN", r.getId(), r.getReturnNo(), ri.getReason(), ri.getReqItemId(), STOCK_DISPENSE);
            Charge neg = charges.reversePartial(it.getChargeId(), it.getAdmissionId(), ri.getQty(),
                    ri.getReason() == null ? "病区退药 " + r.getReturnNo() : ri.getReason(), u.displayName());
            amount = amount.add(neg.getAmount().negate());
            it.setReturnedQty(it.getReturnedQty().add(ri.getQty()));
            items.updateById(it);
            // 停止 / 作废 / 未执行的执行记录释放（之后撤销未执行可重新领药）
            List<IpReqExec> ls = links.selectList(new LambdaQueryWrapper<IpReqExec>().eq(IpReqExec::getReqItemId, it.getId()).eq(IpReqExec::getStatus, IpReqExec.ACTIVE));
            Map<Long, DrugNeed> live = liveNeeds(ls);
            ls.stream().filter(l -> !live.containsKey(l.getId())).forEach(this::releaseLink);
        }
        IpReturn x = ret(id);
        x.setAmount(amount);
        x.setConfirmedBy(u.staffId());
        x.setConfirmedName(u.displayName());
        x.setConfirmedAt(LocalDateTime.now());
        returns.updateById(x);
        return returnDetail(id);
    }

    @Transactional
    public ReturnVO rejectReturn(Long id, String reason) {
        IpReturn r = ret(id);
        access.require(r.getPharmacyId());
        String rs = trim(reason, 200);
        if (rs == null) throw new BizException("ipr.reasonRequired");
        if (returns.transit(id, IpReturn.SUBMITTED, IpReturn.REJECTED) != 1) throw new BizException("ipr.returnNotPending");
        IpReturn x = ret(id);
        x.setRejectReason(rs);
        x.setConfirmedBy(CurrentUser.get().staffId());
        x.setConfirmedName(CurrentUser.get().displayName());
        x.setConfirmedAt(LocalDateTime.now());
        returns.updateById(x);
        return toVO(ret(id));
    }

    // ------------------------------------------------------------------ 内部：计算

    /** 未领的用药需求（排除已在有效领药单里的执行记录）。 */
    private List<DrugNeed> open(Long wardId, String kind, LocalDate date) {
        String k = kind(kind);
        List<DrugNeed> needs = supply.needs(wardId, k, IpReq.DAILY.equals(k) ? planDate(date) : LocalDate.now());
        if (needs.isEmpty()) return needs;
        Set<Long> taken = links.selectList(new LambdaQueryWrapper<IpReqExec>().in(IpReqExec::getExecId, needs.stream().map(DrugNeed::execId).collect(Collectors.toSet()))
                .eq(IpReqExec::getStatus, IpReqExec.ACTIVE)).stream().map(IpReqExec::getExecId).collect(Collectors.toSet());
        Map<Long, AdmissionVO> am = admissionMap(needs.stream().map(DrugNeed::admissionId).collect(Collectors.toSet()));
        return needs.stream().filter(n -> !taken.contains(n.execId()) && n.pharmacyId() != null && n.needQty().signum() > 0)
                .filter(n -> { AdmissionVO a = am.get(n.admissionId()); return a != null && "IN_WARD".equals(a.status()); }).toList();
    }

    private List<ItemVO> toPreview(List<DrugNeed> needs) {
        if (needs.isEmpty()) return List.of();
        Map<String, Drug> dm = drugMap(needs);
        Map<Long, AdmissionVO> am = admissionMap(needs.stream().map(DrugNeed::admissionId).collect(Collectors.toSet()));
        Map<String, List<DrugNeed>> by = needs.stream().collect(Collectors.groupingBy(n -> n.pharmacyId() + "|" + n.admissionId() + "|" + n.drugCode(),
                LinkedHashMap::new, Collectors.toList()));
        List<ItemVO> out = new ArrayList<>();
        for (List<DrugNeed> ns : by.values()) {
            DrugNeed n = ns.getFirst();
            AdmissionVO a = am.get(n.admissionId());
            Drug d = dm.get(n.drugCode());
            BigDecimal need = sum(ns);
            out.add(new ItemVO(null, n.admissionId(), a.bedNo(), a.patientName(), a.admissionNo(), n.pharmacyId(), access.name(n.pharmacyId()), nameEn(n.pharmacyId()), n.drugCode(),
                    n.drugName(), d == null ? null : d.getNameEn(), n.spec(), n.unit(), need, round(need, d), (int) ns.stream().map(DrugNeed::execId).distinct().count(),
                    usage(n), ns.stream().map(DrugNeed::planAt).distinct().sorted().toList(), null, null, null, List.of()));
        }
        out.sort(Comparator.comparing((ItemVO v) -> v.bedNo() == null ? "~" : String.format("%6s", v.bedNo())).thenComparing(ItemVO::drugCode));
        return out;
    }

    private static String usage(DrugNeed n) {
        String unit = n.doseUnit() != null ? n.doseUnit() : n.unit() == null ? "" : n.unit();   // 无剂量单位的药品按最小单位开（如"片"）
        if ("HERBAL".equals(n.category()))
            return (n.dose() == null ? "" : fmt(n.dose()) + unit) + (n.herbDoses() == null ? "" : "×" + n.herbDoses());
        return (n.dose() == null ? "" : fmt(n.dose()) + unit) + " " + (n.route() == null ? "" : n.route())
                + " " + (n.frequency() == null ? "" : n.frequency());
    }

    /** 链接对应的执行记录里仍需要用药的（待执行、已执行）：link id → 需求。 */
    private Map<Long, DrugNeed> liveNeeds(List<IpReqExec> ls) {
        if (ls.isEmpty()) return Map.of();
        Map<Long, List<DrugNeed>> byExec = supply.byExecIds(ls.stream().map(IpReqExec::getExecId).collect(Collectors.toSet())).stream()
                .collect(Collectors.groupingBy(DrugNeed::execId));
        Map<Long, DrugNeed> out = new HashMap<>();
        for (IpReqExec l : ls) {
            DrugNeed n = byExec.getOrDefault(l.getExecId(), List.of()).stream().filter(x -> x.orderId().equals(l.getOrderId())).findFirst().orElse(null);
            if (n != null && ("PENDING".equals(n.execStatus()) || "DONE".equals(n.execStatus()))) out.put(l.getId(), n);
        }
        return out;
    }

    private record Calc(BigDecimal returnable, BigDecimal pending, String reason) {}

    /** 可退数量 = 已发 − 已退 − 退药中 − 仍需用量（取整）。 */
    private Map<Long, Calc> calc(List<IpReqItem> list) {
        if (list.isEmpty()) return Map.of();
        Set<Long> ids = list.stream().map(IpReqItem::getId).collect(Collectors.toSet());
        List<IpReqExec> ls = links.selectList(new LambdaQueryWrapper<IpReqExec>().in(IpReqExec::getReqItemId, ids).eq(IpReqExec::getStatus, IpReqExec.ACTIVE));
        Map<Long, List<DrugNeed>> needsByExec = supply.byExecIds(ls.stream().map(IpReqExec::getExecId).collect(Collectors.toSet())).stream()
                .collect(Collectors.groupingBy(DrugNeed::execId));
        Map<Long, List<IpReqExec>> byItem = ls.stream().collect(Collectors.groupingBy(IpReqExec::getReqItemId));
        Map<Long, BigDecimal> pending = new HashMap<>();
        Set<Long> openReturns = returns.selectList(new LambdaQueryWrapper<IpReturn>().eq(IpReturn::getStatus, IpReturn.SUBMITTED).select(IpReturn::getId))
                .stream().map(IpReturn::getId).collect(Collectors.toSet());
        if (!openReturns.isEmpty())
            returnItems.selectList(new LambdaQueryWrapper<IpReturnItem>().in(IpReturnItem::getReturnId, openReturns).in(IpReturnItem::getReqItemId, ids))
                    .forEach(ri -> pending.merge(ri.getReqItemId(), ri.getQty(), BigDecimal::add));
        Map<String, Drug> dm = drugs.mapByCodes(list.stream().map(IpReqItem::getDrugCode).distinct().toList());
        Map<Long, Calc> out = new HashMap<>();
        for (IpReqItem it : list) {
            BigDecimal still = BigDecimal.ZERO;
            boolean stopped = false, skipped = false;
            for (IpReqExec l : byItem.getOrDefault(it.getId(), List.of())) {
                DrugNeed n = needsByExec.getOrDefault(l.getExecId(), List.of()).stream().filter(x -> x.orderId().equals(l.getOrderId())).findFirst().orElse(null);
                String s = n == null ? "CANCELLED" : n.execStatus();
                if ("PENDING".equals(s) || "DONE".equals(s)) still = still.add(l.getNeedQty());
                else if ("SKIPPED".equals(s)) skipped = true;
                else stopped = true;
            }
            Drug d = dm.get(it.getDrugCode());
            BigDecimal p = pending.getOrDefault(it.getId(), BigDecimal.ZERO);
            BigDecimal r = it.getQty().subtract(it.getReturnedQty()).subtract(p).subtract(round(still, d));
            int scale = d == null || d.getQtyDecimals() == null ? 0 : d.getQtyDecimals();
            r = r.setScale(scale, RoundingMode.FLOOR).max(BigDecimal.ZERO);
            out.put(it.getId(), new Calc(r, p, stopped ? "STOPPED" : skipped ? "SKIPPED" : null));
        }
        return out;
    }

    private void release(Long itemId, Long except) {
        for (IpReqExec l : links.selectList(new LambdaQueryWrapper<IpReqExec>().eq(IpReqExec::getReqItemId, itemId).eq(IpReqExec::getStatus, IpReqExec.ACTIVE)))
            if (!l.getId().equals(except)) releaseLink(l);
    }

    private void releaseLink(IpReqExec l) {
        IpReqExec x = links.selectById(l.getId());
        if (x == null || IpReqExec.RELEASED.equals(x.getStatus())) return;
        x.setStatus(IpReqExec.RELEASED);
        links.updateById(x);
    }

    /** 向上取整到药品的数量精度（默认整数）。 */
    private static BigDecimal round(BigDecimal q, Drug d) {
        int scale = d == null || d.getQtyDecimals() == null ? 0 : d.getQtyDecimals();
        return q.setScale(scale, RoundingMode.CEILING);
    }

    private static BigDecimal sum(List<DrugNeed> ns) {
        return ns.stream().map(DrugNeed::needQty).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal unitPrice(IpReqItem it) {
        if (it.getChargeId() == null) return BigDecimal.ZERO;
        try { return charges.getOfVisit(it.getChargeId(), it.getAdmissionId()).getUnitPrice(); } catch (BizException e) { return BigDecimal.ZERO; }
    }

    // ------------------------------------------------------------------ 内部：查询与转换

    private void checkReqAccess(IpReq r) {
        if (access.allowed(r.getPharmacyId()) && CurrentUser.get().has("pharmacy:ipdisp")) return;
        admissions.checkWardAccess(r.getWardId());
    }

    private List<ReqVO> reqList(LambdaQueryWrapper<IpReq> w, LocalDate from, LocalDate to, String status) {
        if (status != null && !status.isBlank() && !"ALL".equals(status)) w.eq(IpReq::getStatus, status);
        LocalDate f = from == null ? LocalDate.now().minusDays(7) : from;
        w.ge(IpReq::getSubmittedAt, f.atStartOfDay());
        if (to != null) w.lt(IpReq::getSubmittedAt, to.plusDays(1).atStartOfDay());
        w.orderByDesc(IpReq::getSubmittedAt).last("LIMIT 200");
        return reqs.selectList(w).stream().map(this::toVO).toList();
    }

    private List<ReturnVO> returnList(LambdaQueryWrapper<IpReturn> w, LocalDate from, LocalDate to, String status) {
        if (status != null && !status.isBlank() && !"ALL".equals(status)) w.eq(IpReturn::getStatus, status);
        LocalDate f = from == null ? LocalDate.now().minusDays(7) : from;
        w.ge(IpReturn::getSubmittedAt, f.atStartOfDay());
        if (to != null) w.lt(IpReturn::getSubmittedAt, to.plusDays(1).atStartOfDay());
        w.orderByDesc(IpReturn::getSubmittedAt).last("LIMIT 200");
        return returns.selectList(w).stream().map(this::toVO).toList();
    }

    private List<ItemVO> itemVOs(List<IpReqItem> list, IpReq r) {
        Map<Long, AdmissionVO> am = admissionMap(list.stream().map(IpReqItem::getAdmissionId).collect(Collectors.toSet()));
        Map<String, Drug> dm = drugs.mapByCodes(list.stream().map(IpReqItem::getDrugCode).distinct().toList());
        List<IpReqExec> ls = list.isEmpty() ? List.of() : links.selectList(new LambdaQueryWrapper<IpReqExec>().in(IpReqExec::getReqItemId,
                list.stream().map(IpReqItem::getId).toList()));
        Map<Long, List<IpReqExec>> byItem = ls.stream().collect(Collectors.groupingBy(IpReqExec::getReqItemId));
        Map<String, DrugNeed> needs = supply.byExecIds(ls.stream().map(IpReqExec::getExecId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(n -> n.execId() + "|" + n.drugCode(), Function.identity(), (a, b) -> a));
        Map<Long, BigDecimal> amounts = new HashMap<>();
        if (IpReq.DISPENSED.equals(r.getStatus()))
            charges.byIds(list.stream().map(IpReqItem::getChargeId).filter(Objects::nonNull).toList())
                    .forEach(c -> amounts.put(c.getId(), c.getAmount()));
        String phName = access.name(r.getPharmacyId());
        Map<Long, List<StockService.LotUse>> uses = stock.lotUses(list.stream().map(IpReqItem::getId).toList());
        return list.stream().map(it -> {
            AdmissionVO a = am.get(it.getAdmissionId());
            Drug d = dm.get(it.getDrugCode());
            List<IpReqExec> mine = byItem.getOrDefault(it.getId(), List.of());
            DrugNeed n = mine.isEmpty() ? null : needs.get(mine.getFirst().getExecId() + "|" + it.getDrugCode());
            return new ItemVO(it.getId(), it.getAdmissionId(), a == null ? null : a.bedNo(), a == null ? null : a.patientName(), a == null ? null : a.admissionNo(),
                    r.getPharmacyId(), phName, nameEn(r.getPharmacyId()), it.getDrugCode(), it.getDrugName(), d == null ? null : d.getNameEn(), it.getSpec(), it.getUnit(), it.getNeedQty(),
                    it.getQty(), it.getDoseCount() == null ? 0 : it.getDoseCount(), n == null ? "" : usage(n),
                    mine.stream().map(l -> { DrugNeed x = needs.get(l.getExecId() + "|" + it.getDrugCode()); return x == null ? null : x.planAt(); })
                            .filter(Objects::nonNull).distinct().sorted().toList(),
                    it.getStatus(), it.getReturnedQty(), it.getChargeId() == null ? null : amounts.get(it.getChargeId()),
                    uses.getOrDefault(it.getId(), List.of()));
        }).sorted(Comparator.comparing((ItemVO v) -> v.bedNo() == null ? "~" : String.format("%6s", v.bedNo())).thenComparing(ItemVO::drugCode)).toList();
    }

    private ReqVO toVO(IpReq r) {
        Dept w = dept(r.getWardId()), p = dept(r.getPharmacyId());
        return new ReqVO(r.getId(), r.getReqNo(), r.getWardId(), w == null ? null : w.getName(), w == null ? null : w.getNameEn(), r.getPharmacyId(),
                p == null ? null : p.getName(), p == null ? null : p.getNameEn(), r.getKind(), r.getPlanDate(), r.getStatus(),
                r.getItemCount() == null ? 0 : r.getItemCount(), r.getPatientCount() == null ? 0 : r.getPatientCount(), r.getAmount(), r.getSubmittedName(),
                r.getSubmittedAt(), r.getDispensedName(), r.getDispensedAt(), r.getCancelReason(), r.getRemark());
    }

    private ReturnVO toVO(IpReturn r) {
        Dept w = dept(r.getWardId()), p = dept(r.getPharmacyId());
        return new ReturnVO(r.getId(), r.getReturnNo(), r.getWardId(), w == null ? null : w.getName(), w == null ? null : w.getNameEn(), r.getPharmacyId(),
                p == null ? null : p.getName(), p == null ? null : p.getNameEn(), r.getStatus(), r.getItemCount() == null ? 0 : r.getItemCount(), r.getAmount(),
                r.getSubmittedName(), r.getSubmittedAt(), r.getConfirmedName(), r.getConfirmedAt(), r.getRejectReason(), r.getRemark());
    }

    private String nameEn(Long pharmacyId) {
        Dept d = dept(pharmacyId);
        return d == null ? null : d.getNameEn();
    }

    private Dept dept(Long id) {
        try { return id == null ? null : depts.get(id); } catch (BizException e) { return null; }
    }

    private Map<Long, AdmissionVO> admissionMap(Set<Long> ids) {
        return admissions.views(ids).stream().collect(Collectors.toMap(AdmissionVO::id, Function.identity()));
    }

    private Map<String, Drug> drugMap(List<DrugNeed> needs) {
        return drugs.mapByCodes(needs.stream().map(DrugNeed::drugCode).distinct().toList());
    }

    private List<IpReqItem> itemsOf(Long reqId) {
        return items.selectList(new LambdaQueryWrapper<IpReqItem>().eq(IpReqItem::getReqId, reqId).orderByAsc(IpReqItem::getId));
    }

    private IpReq req(Long id) {
        IpReq r = id == null ? null : reqs.selectById(id);
        if (r == null) throw BizException.notFound("drugReq");
        return r;
    }

    private IpReturn ret(Long id) {
        IpReturn r = id == null ? null : returns.selectById(id);
        if (r == null) throw BizException.notFound("drugReturn");
        return r;
    }

    private static String kind(String k) {
        if (IpReq.DAILY.equals(k) || IpReq.TEMP.equals(k)) return k;
        throw new BizException("error.validation", "kind");
    }

    /** 长期医嘱领药日期只能是今天或明天。 */
    private static LocalDate planDate(LocalDate d) {
        LocalDate today = LocalDate.now();
        LocalDate x = d == null ? today.plusDays(1) : d;
        if (x.isBefore(today) || x.isAfter(today.plusDays(1))) throw new BizException("ipr.badDate");
        return x;
    }

    static String fmt(BigDecimal v) { return v == null ? "0" : v.stripTrailingZeros().toPlainString(); }

    private static String trim(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}

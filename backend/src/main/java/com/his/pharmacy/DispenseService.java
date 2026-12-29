package com.his.pharmacy;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.billing.ChargeService;
import com.his.billing.RefundService;
import com.his.clinical.ClinicService;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.patient.Patient;
import com.his.patient.PatientDtos.PatientDetail;
import com.his.patient.PatientService;
import com.his.pharmacy.PharmacyEntities.DrugReturn;
import com.his.pharmacy.PharmacyEntities.RxTask;
import com.his.pharmacy.PharmacyEntities.RxTaskItem;
import com.his.pharmacy.PharmacyEntities.StockLog;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 门诊药房：审方（PRE 收费前 / POST 收费后）、配药、发药核对、退药（退回库存并自动生成退费申请）。
 * 只发已缴费、且没有进行中退费申请的药品。
 */
@Service
public class DispenseService {
    private final PharmacyTasks t;
    private final PharmacyAccess access;
    private final StockService stock;
    private final ChargeService charges;
    private final RefundService refunds;
    private final ClinicService clinic;
    private final PatientService patients;
    private final DeptService depts;
    private final PharmacyMappers.DrugReturnMapper returns;
    private final SeqService seq;

    public DispenseService(PharmacyTasks t, PharmacyAccess access, StockService stock, ChargeService charges, RefundService refunds,
                           ClinicService clinic, PatientService patients, DeptService depts, PharmacyMappers.DrugReturnMapper returns, SeqService seq) {
        this.t = t; this.access = access; this.stock = stock; this.charges = charges; this.refunds = refunds; this.clinic = clinic;
        this.patients = patients; this.depts = depts; this.returns = returns; this.seq = seq;
    }

    /** payState：UNPAID 未缴费 / PARTIAL 部分缴费 / PAID 已缴费 / REFUNDED 已退费；ready：可发药品数。 */
    public record TaskVO(Long id, Long rxId, String rxNo, String rxKind, Long pharmacyId, String pharmacyName, String pharmacyNameEn,
                         Long patientId, String patientNo, String patientName, String genderCode, String age, Long visitId,
                         String deptName, String deptNameEn, String doctorName, LocalDate rxDate, LocalDateTime createdAt,
                         String reviewStatus, String reviewComment, String reviewerName, LocalDateTime reviewedAt,
                         String status, String closeReason, String preparedName, LocalDateTime preparedAt,
                         String dispensedName, LocalDateTime dispensedAt, BigDecimal amount, String payState,
                         int itemCount, int ready, boolean expired) {}
    /** 明细：chargeStatus 为费用状态；refunding 表示有进行中的退费申请。 */
    public record ItemVO(Long id, Long rxItemId, String drugCode, String drugName, String spec, BigDecimal qty, String unit, String status,
                         String chargeStatus, boolean refunding, BigDecimal amount, LocalDateTime dispensedAt, LocalDateTime returnedAt,
                         Long returnId, List<StockService.LotUse> lots) {}
    public record ReturnVO(Long id, String returnNo, String reason, Integer itemCount, BigDecimal amount, String operatorName,
                           LocalDateTime createdAt, List<String> refundRequestIds) {}
    public record TaskDetail(TaskVO task, ClinicService.RxVO rx, PatientDetail patient, List<ItemVO> items, List<ReturnVO> returns,
                             boolean preReview) {}
    public record ReviewForm(boolean ok, String comment) {}
    public record ReturnForm(List<Long> itemIds, String reason) {}

    // ---------------------------------------------------------------- 查询

    /** 审方队列：PENDING 待审核（未关闭）/ DONE 指定日期已审核。 */
    public PageResult<TaskVO> reviewQueue(PageQuery q, Long pharmacyId, String state, LocalDate date) {
        access.require(pharmacyId);
        var w = new LambdaQueryWrapper<RxTask>().eq(RxTask::getPharmacyId, pharmacyId);
        if ("DONE".equals(state)) {
            LocalDate d = date == null ? LocalDate.now() : date;
            w.ne(RxTask::getReviewStatus, RxTask.PENDING).ge(RxTask::getReviewedAt, d.atStartOfDay()).lt(RxTask::getReviewedAt, d.plusDays(1).atStartOfDay())
                    .orderByDesc(RxTask::getReviewedAt);
        } else {
            w.eq(RxTask::getReviewStatus, RxTask.PENDING).ne(RxTask::getStatus, RxTask.CLOSED).orderByAsc(RxTask::getCreatedAt);
        }
        var page = t.tasks.selectPage(q.toPage(), w);
        return PageResult.of(page, toVOs(page.getRecords()));
    }

    /**
     * 发药队列：READY 可发（已缴费、审核通过或 POST 模式待审）/ WAITING 已签发未缴费 / DONE 指定日期已发药。
     * keyword 匹配处方号、病历号、姓名。
     */
    public PageResult<TaskVO> dispenseQueue(PageQuery q, Long pharmacyId, String state, LocalDate date, String keyword) {
        access.require(pharmacyId);
        var w = new LambdaQueryWrapper<RxTask>().eq(RxTask::getPharmacyId, pharmacyId);
        String k = keyword == null ? "" : keyword.trim();
        if (!k.isEmpty()) {
            List<Long> pids = patients.search(new PageQuery(), k).records().stream().map(p -> p.id()).toList();
            w.and(x -> { x.eq(RxTask::getRxNo, k); if (!pids.isEmpty()) x.or().in(RxTask::getPatientId, pids); });
        }
        if ("DONE".equals(state)) {
            LocalDate d = date == null ? LocalDate.now() : date;
            w.isNotNull(RxTask::getDispensedAt).ge(RxTask::getDispensedAt, d.atStartOfDay()).lt(RxTask::getDispensedAt, d.plusDays(1).atStartOfDay())
                    .orderByDesc(RxTask::getDispensedAt);
            var page = t.tasks.selectPage(q.toPage(), w);
            return PageResult.of(page, toVOs(page.getRecords()));
        }
        // 待发 / 待缴：数量不大（当日处方），取出后按缴费情况筛选
        w.eq(RxTask::getStatus, RxTask.ACTIVE).ne(RxTask::getReviewStatus, RxTask.REJECTED);
        if (access.preReview()) w.eq(RxTask::getReviewStatus, RxTask.APPROVED);
        w.orderByAsc(RxTask::getCreatedAt).last("LIMIT 500");
        boolean ready = !"WAITING".equals(state);
        List<TaskVO> all = toVOs(t.tasks.selectList(w)).stream().filter(v -> ready == (v.ready() > 0)).filter(v -> ready || !v.expired()).toList();
        var p = q.toPage();
        int from = (int) Math.min((p.getCurrent() - 1) * p.getSize(), all.size());
        int to = (int) Math.min(from + p.getSize(), all.size());
        return new PageResult<>(all.size(), (int) p.getCurrent(), (int) p.getSize(), all.subList(from, to));
    }

    public TaskDetail detail(Long taskId) {
        RxTask task = t.require(taskId);
        TaskVO vo = toVOs(List.of(task)).getFirst();
        return new TaskDetail(vo, clinic.rxForPharmacy(task.getRxId()), patients.detail(task.getPatientId()), itemVOs(task),
                returns.selectList(new LambdaQueryWrapper<DrugReturn>().eq(DrugReturn::getTaskId, taskId).orderByAsc(DrugReturn::getCreatedAt))
                        .stream().map(r -> new ReturnVO(r.getId(), r.getReturnNo(), r.getReason(), r.getItemCount(), r.getAmount(), r.getOperatorName(),
                                r.getCreatedAt(), r.getRefundRequestIds() == null ? List.of() : List.of(r.getRefundRequestIds().split(",")))).toList(),
                access.preReview());
    }

    private List<ItemVO> itemVOs(RxTask task) {
        List<RxTaskItem> list = t.itemsOf(task.getId());
        Map<Long, ChargeService.ChargeInfo> ci = chargeByItem(List.of(task.getRxId()));
        Set<Long> open = refunds.openChargeIds(ci.values().stream().map(ChargeService.ChargeInfo::id).toList());
        Map<Long, List<StockService.LotUse>> uses = stock.lotUses(list.stream().map(RxTaskItem::getId).toList());
        return list.stream().map(i -> {
            ChargeService.ChargeInfo c = ci.get(i.getRxItemId());
            return new ItemVO(i.getId(), i.getRxItemId(), i.getDrugCode(), i.getDrugName(), i.getSpec(), i.getQty(), i.getUnit(), i.getStatus(),
                    c == null ? null : c.status(), c != null && open.contains(c.id()), c == null ? null : c.amount(),
                    i.getDispensedAt(), i.getReturnedAt(), i.getReturnId(), uses.getOrDefault(i.getId(), List.of()));
        }).toList();
    }

    /** 处方明细 → 费用（不含已作废）。 */
    private Map<Long, ChargeService.ChargeInfo> chargeByItem(Collection<Long> rxIds) {
        Map<Long, ChargeService.ChargeInfo> m = new HashMap<>();
        charges.items(ChargeService.SOURCE_RX, rxIds).stream().filter(c -> c.sourceItemId() != null).forEach(c -> m.put(c.sourceItemId(), c));
        return m;
    }

    private List<TaskVO> toVOs(List<RxTask> list) {
        if (list.isEmpty()) return List.of();
        Map<Long, Patient> pm = patients.mapByIds(list.stream().map(RxTask::getPatientId).distinct().toList());
        Map<Long, List<RxTaskItem>> items = t.itemsOf(list.stream().map(RxTask::getId).toList());
        Map<Long, ChargeService.ChargeInfo> ci = chargeByItem(list.stream().map(RxTask::getRxId).toList());
        Set<Long> open = refunds.openChargeIds(ci.values().stream().map(ChargeService.ChargeInfo::id).toList());
        Map<Long, Dept> dm = new HashMap<>();
        return list.stream().map(x -> {
            Patient p = pm.get(x.getPatientId());
            Dept ph = dept(dm, x.getPharmacyId()), dept = dept(dm, x.getDeptId());
            List<RxTaskItem> its = items.getOrDefault(x.getId(), List.of());
            int paid = 0, refunded = 0, ready = 0;
            BigDecimal amount = BigDecimal.ZERO;
            for (RxTaskItem i : its) {
                ChargeService.ChargeInfo c = ci.get(i.getRxItemId());
                if (c == null) continue;
                amount = amount.add(c.amount());
                if ("PAID".equals(c.status())) paid++;
                if ("REFUNDED".equals(c.status())) refunded++;
                if (RxTaskItem.RESERVED.equals(i.getStatus()) && "PAID".equals(c.status()) && !open.contains(c.id())) ready++;
            }
            String pay = refunded > 0 && refunded == its.size() ? "REFUNDED" : paid == 0 ? "UNPAID" : paid + refunded < its.size() ? "PARTIAL" : "PAID";
            return new TaskVO(x.getId(), x.getRxId(), x.getRxNo(), x.getRxKind(), x.getPharmacyId(), ph == null ? null : ph.getName(),
                    ph == null ? null : ph.getNameEn(), x.getPatientId(), p == null ? null : p.getPatientNo(), p == null ? null : p.getName(),
                    p == null ? null : p.getGenderCode(), p == null ? null : patients.toVO(p).age(), x.getVisitId(),
                    dept == null ? null : dept.getName(), dept == null ? null : dept.getNameEn(), x.getDoctorName(), x.getRxDate(), x.getCreatedAt(),
                    x.getReviewStatus(), x.getReviewComment(), x.getReviewerName(), x.getReviewedAt(), x.getStatus(), x.getCloseReason(),
                    x.getPreparedName(), x.getPreparedAt(), x.getDispensedName(), x.getDispensedAt(), amount, pay, its.size(), ready,
                    RxTask.ACTIVE.equals(x.getStatus()) && t.expired(x));
        }).toList();
    }

    private Dept dept(Map<Long, Dept> cache, Long id) {
        if (id == null) return null;
        return cache.computeIfAbsent(id, k -> { try { return depts.get(k); } catch (BizException e) { return null; } });
    }

    // ---------------------------------------------------------------- 审方

    @Transactional
    public TaskDetail review(Long taskId, ReviewForm f) {
        RxTask task = t.require(taskId);
        if (RxTask.CLOSED.equals(task.getStatus())) throw new BizException("pharmacy.taskClosed");
        if (!RxTask.PENDING.equals(task.getReviewStatus())) throw new BizException("pharmacy.alreadyReviewed");
        String comment = StockService.trim(f.comment(), 300);
        if (!f.ok() && comment == null) throw new BizException("pharmacy.rejectReasonRequired");
        SessionUser u = CurrentUser.get();
        task.setReviewStatus(f.ok() ? RxTask.APPROVED : RxTask.REJECTED);
        task.setReviewComment(comment);
        task.setReviewerId(u.userId());
        task.setReviewerName(u.displayName());
        task.setReviewedAt(LocalDateTime.now());
        if (t.tasks.updateById(task) != 1) throw new BizException("error.concurrentUpdate");
        if (!f.ok()) {
            // 退回：释放预占，未缴费的费用作废；已缴费的（POST 模式）由收费处退费
            t.release(t.itemsOf(taskId));
            t.refresh(taskId, RxTask.CLOSE_REJECTED);
            t.cancelUnpaidCharges(task.getRxId());
        }
        return detail(taskId);
    }

    // ---------------------------------------------------------------- 配药 / 发药

    /** 配药（可选步骤）：记录配药人，前端同时打印用药标签。 */
    @Transactional
    public TaskDetail prepare(Long taskId) {
        RxTask task = t.require(taskId);
        if (RxTask.CLOSED.equals(task.getStatus())) throw new BizException("pharmacy.taskClosed");
        if (!RxTask.APPROVED.equals(task.getReviewStatus())) throw new BizException("pharmacy.notApproved");
        task.setPreparedName(CurrentUser.get().displayName());
        task.setPreparedAt(LocalDateTime.now());
        if (t.tasks.updateById(task) != 1) throw new BizException("error.concurrentUpdate");
        return detail(taskId);
    }

    /** 发药：发出所有已缴费、无进行中退费申请的预占药品，扣减库存。 */
    @Transactional
    public TaskDetail dispense(Long taskId) {
        RxTask task = t.require(taskId);
        if (RxTask.CLOSED.equals(task.getStatus())) throw new BizException("pharmacy.taskClosed");
        if (!RxTask.APPROVED.equals(task.getReviewStatus())) throw new BizException("pharmacy.notApproved");
        Map<Long, ChargeService.ChargeInfo> ci = chargeByItem(List.of(task.getRxId()));
        Set<Long> open = refunds.openChargeIds(ci.values().stream().map(ChargeService.ChargeInfo::id).toList());
        List<RxTaskItem> ready = t.itemsOf(taskId).stream().filter(i -> RxTaskItem.RESERVED.equals(i.getStatus())).filter(i -> {
            ChargeService.ChargeInfo c = ci.get(i.getRxItemId());
            return c != null && "PAID".equals(c.status()) && !open.contains(c.id());
        }).toList();
        if (ready.isEmpty()) throw new BizException("pharmacy.nothingToDispense");
        LocalDateTime now = LocalDateTime.now();
        for (RxTaskItem i : ready) {
            if (t.items.transit(i.getId(), RxTaskItem.RESERVED, RxTaskItem.DISPENSED) != 1) throw new BizException("error.concurrentUpdate");
            RxTaskItem cur = t.items.selectById(i.getId());
            cur.setDispensedAt(now);
            t.items.updateById(cur);
            stock.dispense(task.getPharmacyId(), i.getDrugCode(), i.getQty(), StockLog.DISPENSE, "TASK", taskId, task.getRxNo(), null, i.getId());
        }
        task = t.tasks.selectById(taskId);
        SessionUser u = CurrentUser.get();
        task.setDispensedBy(u.userId());
        task.setDispensedName(u.displayName());
        task.setDispensedAt(now);
        if (t.tasks.updateById(task) != 1) throw new BizException("error.concurrentUpdate");
        t.refresh(taskId, null);
        return detail(taskId);
    }

    // ---------------------------------------------------------------- 退药

    /** 退药：整行退回库存、留痕，并按原收费单自动生成退费申请（仍需财务审批、收费员办理）。 */
    @Transactional
    public TaskDetail returnDrugs(Long taskId, ReturnForm f) {
        RxTask task = t.require(taskId);
        String reason = StockService.trim(f.reason(), 150);
        if (reason == null) throw new BizException("pharmacy.returnReasonRequired");
        Set<Long> ids = f.itemIds() == null ? Set.of() : new LinkedHashSet<>(f.itemIds());
        if (ids.isEmpty()) throw new BizException("pharmacy.selectReturnItems");
        List<RxTaskItem> list = t.itemsOf(taskId).stream().filter(i -> ids.contains(i.getId())).toList();
        if (list.size() != ids.size() || list.stream().anyMatch(i -> !RxTaskItem.DISPENSED.equals(i.getStatus())))
            throw new BizException("pharmacy.itemNotReturnable");
        Map<Long, ChargeService.ChargeInfo> ci = chargeByItem(List.of(task.getRxId()));
        DrugReturn r = new DrugReturn();
        r.setId(IdWorker.getId());
        r.setReturnNo(seq.next("DRUG_RETURN_NO"));
        r.setTaskId(taskId);
        r.setPharmacyId(task.getPharmacyId());
        r.setPatientId(task.getPatientId());
        r.setReason(reason);
        r.setItemCount(list.size());
        r.setOperatorName(CurrentUser.get().displayName());
        LocalDateTime now = LocalDateTime.now();
        BigDecimal amount = BigDecimal.ZERO;
        Map<Long, List<Long>> bySettlement = new LinkedHashMap<>();
        for (RxTaskItem i : list) {
            if (t.items.transit(i.getId(), RxTaskItem.DISPENSED, RxTaskItem.RETURNED) != 1) throw new BizException("error.concurrentUpdate");
            RxTaskItem cur = t.items.selectById(i.getId());
            cur.setReturnId(r.getId());
            cur.setReturnedAt(now);
            t.items.updateById(cur);
            stock.giveBack(task.getPharmacyId(), i.getDrugCode(), i.getQty(), StockLog.RETURN, "RETURN", r.getId(), r.getReturnNo(), reason, i.getId(), StockLog.DISPENSE);
            ChargeService.ChargeInfo c = ci.get(i.getRxItemId());
            if (c != null && "PAID".equals(c.status()) && c.settlementId() != null) {
                amount = amount.add(c.amount());
                bySettlement.computeIfAbsent(c.settlementId(), k -> new ArrayList<>()).add(c.id());
            }
        }
        List<String> reqIds = new ArrayList<>();
        for (var e : bySettlement.entrySet())
            reqIds.add(String.valueOf(refunds.apply(new RefundService.ApplyForm(e.getKey(), e.getValue(),
                    "退药 " + r.getReturnNo() + "：" + reason)).id()));
        r.setAmount(amount);
        r.setRefundRequestIds(reqIds.isEmpty() ? null : String.join(",", reqIds));
        returns.insert(r);
        t.refresh(taskId, RxTask.CLOSE_RETURNED);
        return detail(taskId);
    }

    /** 当前药房参数（前端据此显示审方方式）。 */
    public Map<String, Object> settings() {
        return Map.of("preReview", access.preReview(), "rxValidDays", access.validDays());
    }
}

package com.his.ipd;

import com.his.billing.BillingEntities.IpUndo;
import com.his.billing.InpatientSettleService;
import com.his.billing.IpUndoService;
import com.his.billing.Settlement;
import com.his.billing.SettlementService;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.ipd.AdmissionService.AdmissionVO;
import com.his.ipd.IpdEntities.Admission;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 住院处出院结算（IPD-14）：生成结算单、收费（押金多退少补）、作废待缴费单、撤销申请与执行。
 * 结算金额与支付由收费模块处理，这里负责住院记录状态校验与展示组装。
 */
@Service
public class IpdSettleService {
    private final AdmissionService admissions;
    private final InpatientSettleService settle;
    private final SettlementService settlements;
    private final IpUndoService undos;

    public IpdSettleService(AdmissionService admissions, InpatientSettleService settle, SettlementService settlements, IpUndoService undos) {
        this.admissions = admissions; this.settle = settle; this.settlements = settlements; this.undos = undos;
    }

    /** 结算页：住院信息、待结算账单（按类别）、当前待缴费单、历次结算单与冲销单、撤销申请。 */
    public record SettleView(AdmissionVO admission, InpatientSettleService.Bill bill, SettlementService.SettlementVO pending,
                             List<SettlementService.SettlementVO> history, List<InpatientSettleService.CategoryRow> settledCategories,
                             List<UndoVO> undos, int days) {}

    public record UndoVO(Long id, String requestNo, Long settlementId, String settleNo, Long admissionId, String admissionNo,
                         String patientName, String deptName, String deptNameEn, BigDecimal amount, BigDecimal selfPay, String settleType,
                         String reason, String status, String applicantName, LocalDateTime createdAt, String approverName,
                         LocalDateTime approvedAt, String approveComment, String refundSettleNo, String doneName, LocalDateTime doneAt,
                         boolean mine) {}

    public record UndoForm(Long settlementId, String reason) {}
    public record ApproveForm(Boolean ok, String comment) {}

    public PageResult<AdmissionVO> page(PageQuery q, String status, String keyword) {
        String st = status == null || status.isBlank() ? Admission.DISCHARGED : status;
        if (!Set.of(Admission.DISCHARGED, Admission.SETTLED).contains(st)) throw new BizException("error.validation", "status");
        return admissions.page(q, new AdmissionService.Query(null, null, st, keyword, null, null));
    }

    public SettleView view(Long id) {
        AdmissionVO a = admissions.view(id);
        Settlement p = settle.pendingOf(id);
        List<SettlementService.SettlementVO> history = settle.history(id).stream()
                .filter(s -> !Settlement.PENDING.equals(s.getStatus()) && !Settlement.SETTLING.equals(s.getStatus()))
                .map(s -> settlements.view(s.getId())).toList();
        Long settled = history.stream().filter(s -> Settlement.CHARGE.equals(s.kind()) && Settlement.SETTLED.equals(s.status()))
                .map(SettlementService.SettlementVO::id).reduce((x, y) -> y).orElse(null);
        return new SettleView(a, settle.bill(id), p == null ? null : settlements.view(p.getId()), history,
                settled == null ? List.of() : settle.categoriesOf(settled), toUndoVOs(undos.list(null, null, null, id)), days(a));
    }

    /** 住院天数：出院日期 − 入院日期，当天入出院算 1 天。 */
    static int days(AdmissionVO a) {
        LocalDate in = a.admittedAt().toLocalDate();
        LocalDate out = a.dischargedAt() == null ? LocalDate.now() : a.dischargedAt().toLocalDate();
        return (int) Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(in, out));
    }

    /** 生成出院结算待缴费单（已有则直接返回）。 */
    public SettleView prepare(Long id) {
        Admission a = admissions.get(id);
        if (!Admission.DISCHARGED.equals(a.getStatus())) throw new BizException("ips.notDischarged");
        if (settle.pendingOf(id) == null) {
            Settlement s = settle.prepare(a.getPatientId(), id, admissions.insContext(id));
            admissions.setSettlement(id, s.getId());
        }
        return view(id);
    }

    public SettlementService.SettlementVO pay(Long id, SettlementService.PayForm f) {
        return settle.pay(pendingId(id), f);
    }

    /** 移动支付结果轮询。 */
    public SettlementService.SettlementVO refresh(Long id, Long settlementId) {
        Settlement s = settlements.get(settlementId);
        if (!id.equals(s.getVisitId()) || !InpatientSettleService.BIZ.equals(s.getBizType())) throw BizException.notFound("settlement");
        return settlements.refresh(settlementId);
    }

    public SettleView cancel(Long id, String reason) {
        settle.cancel(pendingId(id), reason == null || reason.isBlank() ? "作废出院结算单" : reason);
        return view(id);
    }

    private Long pendingId(Long id) {
        Settlement p = settle.pendingOf(id);
        if (p == null) throw new BizException("ips.noPending");
        return p.getId();
    }

    // ------------------------------------------------------------------ 撤销结算

    public UndoVO applyUndo(Long id, UndoForm f) {
        if (f == null || f.settlementId() == null) throw new BizException("error.validation", "settlementId");
        Settlement s = settlements.get(f.settlementId());
        if (!id.equals(s.getVisitId())) throw BizException.notFound("settlement");
        return toUndoVOs(List.of(undos.apply(f.settlementId(), f.reason()))).getFirst();
    }

    public UndoVO approveUndo(Long undoId, ApproveForm f) {
        return toUndoVOs(List.of(undos.approve(undoId, f != null && Boolean.TRUE.equals(f.ok()), f == null ? null : f.comment()))).getFirst();
    }

    public UndoVO cancelUndo(Long undoId) { return toUndoVOs(List.of(undos.cancel(undoId))).getFirst(); }

    public UndoVO executeUndo(Long undoId) { return toUndoVOs(List.of(undos.execute(undoId))).getFirst(); }

    public List<UndoVO> undoList(String status, LocalDate from, LocalDate to) { return toUndoVOs(undos.list(status, from, to, null)); }

    private List<UndoVO> toUndoVOs(List<IpUndo> list) {
        if (list.isEmpty()) return List.of();
        Map<Long, AdmissionVO> am = admissions.views(list.stream().map(IpUndo::getVisitId).distinct().toList()).stream()
                .collect(Collectors.toMap(AdmissionVO::id, Function.identity(), (x, y) -> x));
        Long me = com.his.security.CurrentUser.idOrNull();
        List<UndoVO> out = new ArrayList<>();
        for (IpUndo x : list) {
            AdmissionVO a = am.get(x.getVisitId());
            Settlement s = settlements.get(x.getSettlementId());
            Settlement r = x.getRefundSettlementId() == null ? null : settlements.get(x.getRefundSettlementId());
            out.add(new UndoVO(x.getId(), x.getRequestNo(), x.getSettlementId(), s.getSettleNo(), x.getVisitId(), a == null ? null : a.admissionNo(),
                    a == null ? null : a.patientName(), a == null ? null : a.deptName(), a == null ? null : a.deptNameEn(), x.getAmount(),
                    s.getSelfPay(), s.getSettleType(), x.getReason(), x.getStatus(), x.getApplicantName(), x.getCreatedAt(), x.getApproverName(),
                    x.getApprovedAt(), x.getApproveComment(), r == null ? null : r.getSettleNo(), x.getDoneName(), x.getDoneAt(),
                    me != null && me.equals(x.getApplicantId())));
        }
        return out;
    }
}

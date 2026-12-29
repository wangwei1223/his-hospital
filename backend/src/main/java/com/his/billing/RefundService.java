package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.billing.BillingEntities.RefundRequest;
import com.his.billing.BillingEntities.RefundRequestItem;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.patient.Patient;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 门诊退费（OPD-13）：收费员按项目申请 → 财务审批（不能审批自己的申请）→ 收费员办理退款（原路退回、发票红冲重开）。
 * 挂号费走退号流程，不在这里退。已发药、已执行等由 {@link ChargeRefundGuard} 拦截。
 */
@Service
public class RefundService {
    public static final String BIZ_REGISTER = "REGISTER";

    private final BillingMappers.RefundRequestMapper requests;
    private final BillingMappers.RefundRequestItemMapper items;
    private final BillingMappers.SettlementMapper settlements;
    private final BillingMappers.ChargeMapper charges;
    private final SettlementService settlementService;
    private final SeqService seq;
    private final PatientService patients;
    private final Map<String, ChargeRefundGuard> guards = new HashMap<>();

    public RefundService(BillingMappers.RefundRequestMapper requests, BillingMappers.RefundRequestItemMapper items,
                         BillingMappers.SettlementMapper settlements, BillingMappers.ChargeMapper charges, SettlementService settlementService,
                         SeqService seq, PatientService patients, List<ChargeRefundGuard> guardList) {
        this.requests = requests; this.items = items; this.settlements = settlements; this.charges = charges;
        this.settlementService = settlementService; this.seq = seq; this.patients = patients;
        guardList.forEach(g -> guards.put(g.sourceType(), g));
    }

    public record ApplyForm(Long settlementId, List<Long> chargeIds, String reason) {}

    public record ItemVO(Long chargeId, String itemName, String spec, String unit, BigDecimal qty, BigDecimal amount, String chargeStatus) {}

    public record RequestVO(Long id, String requestNo, Long settlementId, String settleNo, Long patientId, String patientName, String patientNo,
                            BigDecimal amount, String reason, String status, String applicantName, LocalDateTime createdAt, String approverName,
                            LocalDateTime approvedAt, String approveComment, Long refundSettlementId, String refundSettleNo, BigDecimal refundSelfPay,
                            BigDecimal estRefund, boolean estUnknown, LocalDateTime doneAt, boolean mine, List<ItemVO> items) {}

    // ------------------------------------------------------------------ 申请

    @Transactional
    public RequestVO apply(ApplyForm f) {
        if (f.reason() == null || f.reason().isBlank()) throw new BizException("billing.refundReasonRequired");
        Settlement s = settlements.selectById(f.settlementId());
        if (s == null || !Settlement.CHARGE.equals(s.getKind())) throw BizException.notFound("settlement");
        if (BIZ_REGISTER.equals(s.getBizType())) throw new BizException("billing.registerUseCancel");
        if (InpatientAccountService.BIZ_DEPOSIT.equals(s.getBizType())) throw new BizException("billing.depositUseIpd");
        if (!Set.of(Settlement.SETTLED, Settlement.PARTIAL).contains(s.getStatus())) throw new BizException("billing.notRefundable");
        Set<Long> ids = f.chargeIds() == null ? Set.of() : new LinkedHashSet<>(f.chargeIds());
        if (ids.isEmpty()) throw new BizException("billing.selectRefundItems");
        List<Charge> rows = charges.selectByIds(ids);
        if (rows.size() != ids.size() || rows.stream().anyMatch(c -> !s.getId().equals(c.getSettlementId()) || !Charge.PAID.equals(c.getStatus())))
            throw new BizException("billing.chargeNotRefundable");
        // 同一项目不能有两个进行中的申请
        List<Long> open = requests.selectList(new LambdaQueryWrapper<RefundRequest>().eq(RefundRequest::getSettlementId, s.getId())
                .in(RefundRequest::getStatus, RefundRequest.PENDING, RefundRequest.APPROVED)).stream().map(RefundRequest::getId).toList();
        if (!open.isEmpty() && items.exists(new LambdaQueryWrapper<RefundRequestItem>().in(RefundRequestItem::getRequestId, open)
                .in(RefundRequestItem::getChargeId, ids))) throw new BizException("billing.refundInProgress");
        guard(rows);
        SessionUser u = CurrentUser.get();
        RefundRequest r = new RefundRequest();
        r.setId(IdWorker.getId());
        r.setRequestNo(seq.next("REFUND_REQ_NO"));
        r.setSettlementId(s.getId());
        r.setPatientId(s.getPatientId());
        r.setVisitId(s.getVisitId());
        r.setAmount(rows.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        r.setReason(f.reason().trim().length() > 200 ? f.reason().trim().substring(0, 200) : f.reason().trim());
        r.setStatus(RefundRequest.PENDING);
        r.setApplicantId(u.userId());
        r.setApplicantName(u.displayName());
        requests.insert(r);
        for (Charge c : rows) {
            RefundRequestItem i = new RefundRequestItem();
            i.setRequestId(r.getId());
            i.setChargeId(c.getId());
            i.setAmount(c.getAmount());
            items.insert(i);
        }
        return view(r.getId());
    }

    /** 有进行中（待审批 / 已批准）退费申请的费用。药房发药前排除这些药品。 */
    public Set<Long> openChargeIds(Collection<Long> chargeIds) {
        if (chargeIds == null || chargeIds.isEmpty()) return Set.of();
        List<Long> open = requests.selectList(new LambdaQueryWrapper<RefundRequest>()
                .in(RefundRequest::getStatus, RefundRequest.PENDING, RefundRequest.APPROVED)).stream().map(RefundRequest::getId).toList();
        if (open.isEmpty()) return Set.of();
        Set<Long> out = new HashSet<>();
        items.selectList(new LambdaQueryWrapper<RefundRequestItem>().in(RefundRequestItem::getRequestId, open)
                .in(RefundRequestItem::getChargeId, chargeIds)).forEach(i -> out.add(i.getChargeId()));
        return out;
    }

    private void guard(List<Charge> rows) {
        Map<String, List<Charge>> by = new HashMap<>();
        rows.forEach(c -> by.computeIfAbsent(c.getSourceType(), k -> new ArrayList<>()).add(c));
        by.forEach((type, list) -> { ChargeRefundGuard g = guards.get(type); if (g != null) g.check(list); });
    }

    // ------------------------------------------------------------------ 审批

    @Transactional
    public RequestVO approve(Long id, boolean ok, String comment) {
        RefundRequest r = get(id);
        SessionUser u = CurrentUser.get();
        if (u.userId().equals(r.getApplicantId())) throw new BizException("billing.cannotApproveOwn");
        if (!ok && (comment == null || comment.isBlank())) throw new BizException("billing.rejectReasonRequired");
        if (requests.transit(id, RefundRequest.PENDING, ok ? RefundRequest.APPROVED : RefundRequest.REJECTED) != 1)
            throw new BizException("billing.refundStatusChanged");
        r = get(id);
        r.setApproverId(u.userId());
        r.setApproverName(u.displayName());
        r.setApprovedAt(LocalDateTime.now());
        r.setApproveComment(comment == null ? null : comment.trim().length() > 200 ? comment.trim().substring(0, 200) : comment.trim());
        requests.updateById(r);
        return view(id);
    }

    /** 撤销（申请人，待审批或已批准未退款）。 */
    @Transactional
    public RequestVO cancel(Long id) {
        RefundRequest r = get(id);
        if (!CurrentUser.get().userId().equals(r.getApplicantId())) throw new BizException("billing.notYourRequest");
        if (requests.transit(id, RefundRequest.PENDING, RefundRequest.CANCELLED) != 1
                && requests.transit(id, RefundRequest.APPROVED, RefundRequest.CANCELLED) != 1) throw new BizException("billing.refundStatusChanged");
        return view(id);
    }

    // ------------------------------------------------------------------ 办理退款

    /** 已批准的申请办理退款（外部接口在事务外调用，不加 @Transactional）。 */
    public RequestVO execute(Long id) {
        RefundRequest r = get(id);
        if (!RefundRequest.APPROVED.equals(r.getStatus())) throw new BizException("billing.refundNotApproved");
        List<Long> chargeIds = items.selectList(new LambdaQueryWrapper<RefundRequestItem>().eq(RefundRequestItem::getRequestId, id))
                .stream().map(RefundRequestItem::getChargeId).toList();
        guard(charges.selectByIds(chargeIds));
        SettlementService.SettlementVO ref = settlementService.refundCharges(r.getSettlementId(), chargeIds, r.getReason(), id);
        RefundRequest cur = get(id);
        cur.setStatus(RefundRequest.DONE);
        cur.setRefundSettlementId(ref.id());
        cur.setDoneAt(LocalDateTime.now());
        requests.updateById(cur);
        return view(id);
    }

    // ------------------------------------------------------------------ 查询

    /** @param mineOnly 只看自己申请的 */
    public PageResult<RequestVO> page(PageQuery q, String status, LocalDate from, LocalDate to, boolean mineOnly) {
        LambdaQueryWrapper<RefundRequest> w = new LambdaQueryWrapper<RefundRequest>()
                .eq(status != null && !status.isBlank(), RefundRequest::getStatus, status)
                .ge(from != null, RefundRequest::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, RefundRequest::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                // 无审批权限的：自己申请的 + 已批准待办理的（药房退药自动生成的申请也由收费员办理）
                .and(mineOnly, x -> x.eq(RefundRequest::getApplicantId, CurrentUser.get().userId()).or().eq(RefundRequest::getStatus, RefundRequest.APPROVED))
                .orderByDesc(RefundRequest::getCreatedAt);
        var page = requests.selectPage(q.toPage(), w);
        Map<Long, Patient> ps = patients.mapByIds(page.getRecords().stream().map(RefundRequest::getPatientId).toList());
        return PageResult.of(page, r -> toVO(r, ps.get(r.getPatientId()), false));
    }

    public RequestVO view(Long id) {
        RefundRequest r = get(id);
        return toVO(r, patients.mapByIds(List.of(r.getPatientId())).get(r.getPatientId()), true);
    }

    /** 某张结算单的退费申请（收费记录详情里显示）。 */
    public List<RequestVO> ofSettlement(Long settlementId) {
        List<RefundRequest> list = requests.selectList(new LambdaQueryWrapper<RefundRequest>().eq(RefundRequest::getSettlementId, settlementId)
                .orderByDesc(RefundRequest::getCreatedAt));
        if (list.isEmpty()) return List.of();
        Patient p = patients.mapByIds(List.of(list.get(0).getPatientId())).get(list.get(0).getPatientId());
        return list.stream().map(r -> toVO(r, p, true)).toList();
    }

    private RefundRequest get(Long id) {
        RefundRequest r = requests.selectById(id);
        if (r == null) throw BizException.notFound("refundRequest");
        return r;
    }

    private RequestVO toVO(RefundRequest r, Patient p, boolean withItems) {
        Settlement s = settlements.selectById(r.getSettlementId());
        Settlement ref = r.getRefundSettlementId() == null ? null : settlements.selectById(r.getRefundSettlementId());
        List<ItemVO> list = List.of();
        if (withItems) {
            List<RefundRequestItem> its = items.selectList(new LambdaQueryWrapper<RefundRequestItem>().eq(RefundRequestItem::getRequestId, r.getId()));
            Map<Long, Charge> cs = new HashMap<>();
            if (!its.isEmpty()) charges.selectByIds(its.stream().map(RefundRequestItem::getChargeId).toList()).forEach(c -> cs.put(c.getId(), c));
            list = its.stream().map(i -> {
                Charge c = cs.get(i.getChargeId());
                return new ItemVO(i.getChargeId(), c == null ? "" : c.getItemName(), c == null ? null : c.getSpec(), c == null ? null : c.getUnit(),
                        c == null ? null : c.getQty(), i.getAmount(), c == null ? null : c.getStatus());
            }).toList();
        }
        // 待审批 / 已批准：预计实退金额（按原价登记，打折或医保支付的部分不退给患者）
        BigDecimal est = null;
        boolean estUnknown = false;
        if (RefundRequest.PENDING.equals(r.getStatus()) || RefundRequest.APPROVED.equals(r.getStatus())) {
            List<Long> ids = items.selectList(new LambdaQueryWrapper<RefundRequestItem>().eq(RefundRequestItem::getRequestId, r.getId()))
                    .stream().map(RefundRequestItem::getChargeId).toList();
            est = settlementService.estimateSelfRefund(r.getSettlementId(), ids);
            estUnknown = est == null;
        }
        Long me = CurrentUser.idOrNull();
        return new RequestVO(r.getId(), r.getRequestNo(), r.getSettlementId(), s == null ? null : s.getSettleNo(), r.getPatientId(),
                p == null ? null : p.getName(), p == null ? null : p.getPatientNo(), r.getAmount(), r.getReason(), r.getStatus(), r.getApplicantName(),
                r.getCreatedAt(), r.getApproverName(), r.getApprovedAt(), r.getApproveComment(), r.getRefundSettlementId(),
                ref == null ? null : ref.getSettleNo(), ref == null ? null : ref.getSelfPay().negate(), est, estUnknown, r.getDoneAt(),
                me != null && me.equals(r.getApplicantId()), list);
    }
}

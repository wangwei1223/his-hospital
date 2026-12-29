package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.BillingEntities.IpUndo;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 出院结算撤销申请：住院处申请（写明原因）→ 财务审批（不能批自己的申请）→ 住院处执行撤销。
 * 执行：医保撤销结算（2305）、发票红冲、患者付出的钱回到押金账户、住院记录回到"已出院待结算"。
 */
@Service
public class IpUndoService {
    private final BillingMappers.IpUndoMapper undos;
    private final BillingMappers.SettlementMapper settlements;
    private final InpatientSettleService settle;
    private final SeqService seq;

    public IpUndoService(BillingMappers.IpUndoMapper undos, BillingMappers.SettlementMapper settlements, InpatientSettleService settle, SeqService seq) {
        this.undos = undos; this.settlements = settlements; this.settle = settle; this.seq = seq;
    }

    @Transactional
    public IpUndo apply(Long settlementId, String reason) {
        Settlement s = settlements.selectById(settlementId);
        if (s == null || !Settlement.CHARGE.equals(s.getKind()) || !InpatientSettleService.BIZ.equals(s.getBizType())) throw BizException.notFound("settlement");
        if (!Settlement.SETTLED.equals(s.getStatus())) throw new BizException("ips.notSettled");
        String r = trim(reason);
        if (r == null) throw new BizException("ips.reasonRequired");
        if (undos.exists(new LambdaQueryWrapper<IpUndo>().eq(IpUndo::getSettlementId, settlementId).in(IpUndo::getStatus, IpUndo.PENDING, IpUndo.APPROVED)))
            throw new BizException("ips.undoExists");
        SessionUser u = CurrentUser.get();
        IpUndo x = new IpUndo();
        x.setRequestNo(seq.next("IP_SETTLE_UNDO"));
        x.setSettlementId(settlementId);
        x.setVisitId(s.getVisitId());
        x.setPatientId(s.getPatientId());
        x.setAmount(s.getTotalAmount());
        x.setReason(r);
        x.setStatus(IpUndo.PENDING);
        x.setApplicantId(u.userId());
        x.setApplicantName(u.displayName());
        undos.insert(x);
        return undos.selectById(x.getId());
    }

    @Transactional
    public IpUndo approve(Long id, boolean ok, String comment) {
        IpUndo x = get(id);
        SessionUser u = CurrentUser.get();
        if (u.userId().equals(x.getApplicantId())) throw new BizException("billing.cannotApproveOwn");
        String c = trim(comment);
        if (!ok && c == null) throw new BizException("billing.rejectReasonRequired");
        if (undos.transit(id, IpUndo.PENDING, ok ? IpUndo.APPROVED : IpUndo.REJECTED) != 1) throw new BizException("ips.undoStatusChanged");
        x = get(id);
        x.setApproverId(u.userId());
        x.setApproverName(u.displayName());
        x.setApprovedAt(LocalDateTime.now());
        x.setApproveComment(c);
        undos.updateById(x);
        return get(id);
    }

    /** 申请人取消（待审批或已批准未执行）。 */
    @Transactional
    public IpUndo cancel(Long id) {
        IpUndo x = get(id);
        if (!CurrentUser.get().userId().equals(x.getApplicantId())) throw new BizException("billing.notYourRequest");
        if (undos.transit(id, IpUndo.PENDING, IpUndo.CANCELLED) != 1 && undos.transit(id, IpUndo.APPROVED, IpUndo.CANCELLED) != 1)
            throw new BizException("ips.undoStatusChanged");
        return get(id);
    }

    /** 执行撤销（外部接口在事务外调用）。 */
    public IpUndo execute(Long id) {
        IpUndo x = get(id);
        if (!IpUndo.APPROVED.equals(x.getStatus())) throw new BizException("ips.undoNotApproved");
        SettlementService.SettlementVO ref = settle.undo(x.getSettlementId(), x.getReason(), id);
        SessionUser u = CurrentUser.get();
        IpUndo cur = get(id);
        cur.setStatus(IpUndo.DONE);
        cur.setRefundSettlementId(ref.id());
        cur.setDoneBy(u.userId());
        cur.setDoneName(u.displayName());
        cur.setDoneAt(LocalDateTime.now());
        undos.updateById(cur);
        return get(id);
    }

    public List<IpUndo> list(String status, LocalDate from, LocalDate to, Long visitId) {
        return undos.selectList(new LambdaQueryWrapper<IpUndo>().eq(status != null && !status.isBlank(), IpUndo::getStatus, status)
                .eq(visitId != null, IpUndo::getVisitId, visitId)
                .ge(from != null, IpUndo::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, IpUndo::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(IpUndo::getCreatedAt).last("LIMIT 500"));
    }

    public IpUndo get(Long id) {
        IpUndo x = undos.selectById(id);
        if (x == null) throw BizException.notFound("undo");
        return x;
    }

    private static String trim(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > 200 ? t.substring(0, 200) : t;
    }
}

package com.his.exam;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.exam.ExamEntities.ExamOrder;
import com.his.exam.ExamEntities.ExamReport;
import com.his.exam.ExamEntities.ExamResult;
import com.his.ext.exam.ExamGateway;
import com.his.ext.exam.ExamListener;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * LIS/PACS 回传：签收（检查完成）、标本拒收（回到待采集，可重新采集）、撤销执行（报告作废，可退费）、报告（更正报告覆盖并递增版本）。
 * 重复通知幂等；与当前状态不符的通知忽略（不报错，避免对方无限重发）。
 */
@Slf4j
@Component
public class ExamEventHandler implements ExamListener {
    private static final Set<String> REPORTABLE = Set.of(ExamOrder.WAIT_EXAM, ExamOrder.COLLECTED, ExamOrder.RECEIVED, ExamOrder.REPORTED);
    private final ExamOrders o;
    private final CriticalService criticals;

    public ExamEventHandler(ExamOrders o, CriticalService criticals) { this.o = o; this.criticals = criticals; }

    @Override
    @Transactional
    public void onEvent(ExamGateway.Event e) {
        ExamOrder x = o.byReqNo(e.reqNo());
        if (x == null) throw new BizException("exam.orderNotFound", e.reqNo());
        if (!x.getTarget().equals(e.source().name())) throw new BizException("exam.orderNotFound", e.reqNo());
        LocalDateTime at = e.at() == null ? LocalDateTime.now() : e.at();
        String st = x.getStatus();
        switch (e.type()) {
            case "RECEIVED" -> {
                if (!Set.of(ExamOrder.COLLECTED, ExamOrder.WAIT_EXAM).contains(st)) return;
                x.setStatus(ExamOrder.RECEIVED);
                x.setReceivedAt(at);
                if (x.getSentAt() == null) x.setSentAt(at);
                x.setRejectReason(null);
            }
            case "REJECTED" -> {
                if (!Set.of(ExamOrder.COLLECTED, ExamOrder.RECEIVED).contains(st)) return;
                x.setStatus(ExamOrder.WAIT_COLLECT);
                x.setRejectReason(ExamOrders.trim(e.reason(), 200));
                x.setCollectedAt(null);
                x.setCollectedBy(null);
                x.setCollectorName(null);
                x.setSentAt(null);
                x.setReceivedAt(null);
            }
            case "REVOKED" -> {
                if (!REPORTABLE.contains(st)) return;
                x.setStatus(ExamOrder.REVOKED);
                x.setRevokedAt(at);
                x.setRevokeReason(ExamOrders.trim(e.reason(), 200));
                ExamReport r = o.reportOf(x.getId());
                if (r != null) {
                    r.setWithdrawn(1);
                    o.reports.updateById(r);
                }
                criticals.onWithdrawn(x);
            }
            case "REPORTED" -> {
                if (!REPORTABLE.contains(st)) {
                    log.info("忽略 {} 的报告：执行单状态为 {}", x.getReqNo(), st);
                    return;
                }
                // 同一份报告重复通知：报告不变；状态漏更新时（如补取）仍置为已出报告
                if (!saveReport(x, e.report()) && ExamOrder.REPORTED.equals(st)) return;
                x.setStatus(ExamOrder.REPORTED);
                x.setReportedAt(e.report().reportedAt());
                if (x.getReceivedAt() == null) x.setReceivedAt(at);
                if (x.getSentAt() == null) x.setSentAt(at);
            }
            default -> { return; }
        }
        o.save(x);
    }

    /** @return 报告是否有变化（重复通知同一份报告时返回 false） */
    private boolean saveReport(ExamOrder x, ExamGateway.Report rep) {
        ExamReport r = o.reportOf(x.getId());
        boolean fresh = r == null;
        if (!fresh && rep.reportNo().equals(r.getReportNo()) && !rep.corrected() && !Integer.valueOf(1).equals(r.getWithdrawn())) return false;
        if (fresh) {
            r = new ExamReport();
            r.setOrderId(x.getId());
            r.setRevision(1);
        } else {
            r.setRevision(r.getRevision() + 1);
            o.results.delete(new LambdaQueryWrapper<ExamResult>().eq(ExamResult::getReportId, r.getId()));
        }
        r.setReportNo(rep.reportNo());
        r.setReportKind(rep.kind());
        r.setFindings(rep.findings());
        r.setImpression(rep.impression());
        r.setAccessionNo(rep.accessionNo());
        r.setImageCount(rep.imageCount());
        r.setAbnormal(rep.abnormal() ? 1 : 0);
        r.setCritical(rep.critical() ? 1 : 0);
        r.setReporter(ExamOrders.trim(rep.reporter(), 50));
        r.setVerifier(ExamOrders.trim(rep.verifier(), 50));
        r.setReportedAt(rep.reportedAt());
        r.setWithdrawn(0);
        r.setViewedAt(null);
        if (fresh) o.reports.insert(r); else o.reports.updateById(r);
        ExamReport saved = r;
        int sort = 0;
        for (ExamGateway.Result res : rep.results()) {
            ExamResult row = new ExamResult();
            row.setReportId(r.getId());
            row.setOrderId(x.getId());
            row.setSortNo(sort++);
            row.setItemCode(res.itemCode());
            row.setCode(ExamOrders.trim(res.code(), 30));
            row.setName(ExamOrders.trim(res.name(), 100));
            row.setNameEn(ExamOrders.trim(res.nameEn(), 200));
            row.setValue(ExamOrders.trim(res.value(), 100));
            row.setUnit(ExamOrders.trim(res.unit(), 30));
            row.setRefRange(ExamOrders.trim(res.refRange(), 60));
            row.setFlag(ExamOrders.trim(res.flag(), 4));
            row.setCritical(res.critical() ? 1 : 0);
            o.results.insert(row);
        }
        criticals.onReport(x, saved);    // 危急值：推送开单医生 / 病区护士
        return true;
    }
}

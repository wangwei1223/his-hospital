package com.his.exam;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.exam.ExamEntities.ExamOrder;
import com.his.exam.ExamEntities.ExamReport;
import com.his.ext.exam.ExamGateway;
import com.his.opd.DoctorVisitService;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 报告查询（EXM-03）与接口对账（EXM-05）。查看范围：有报告查询权限的按数据范围（开单科室）；
 * 医生站只能看当前接诊患者的报告。开单医生首次查看报告时记录查看时间（医生站"新报告"提示据此消失）。
 */
@Service
public class ReportService {
    private final ExamOrders o;
    private final ExamViews views;
    private final PatientService patients;
    private final DoctorVisitService visits;
    private final ExamGateway gateway;
    private final ExamEventHandler events;
    private final ExamDispatcher dispatcher;
    private final ParamService params;
    private final com.his.ipd.AdmissionService admissions;

    public ReportService(ExamOrders o, ExamViews views, PatientService patients, DoctorVisitService visits, ExamGateway gateway,
                         ExamEventHandler events, ExamDispatcher dispatcher, ParamService params, com.his.ipd.AdmissionService admissions) {
        this.o = o; this.views = views; this.patients = patients; this.visits = visits; this.gateway = gateway; this.events = events;
        this.dispatcher = dispatcher; this.params = params; this.admissions = admissions;
    }

    /**
     * 报告列表。status：REPORTED 已出报告 / PENDING 未出报告（已缴费未出）/ ALL；flag：ABNORMAL 异常 / CRITICAL 危急。
     * 日期按申请时间。
     */
    public PageResult<ExamViews.OrderRow> page(PageQuery q, String keyword, String status, String requestType, String flag,
                                               LocalDate from, LocalDate to) {
        LambdaQueryWrapper<ExamOrder> w = new LambdaQueryWrapper<ExamOrder>().ne(ExamOrder::getStatus, ExamOrder.CANCELLED);
        Set<Long> scope = scope();
        if (!scope.isEmpty()) w.in(ExamOrder::getDeptId, scope);
        if ("REPORTED".equals(status)) w.eq(ExamOrder::getStatus, ExamOrder.REPORTED);
        else if ("PENDING".equals(status)) w.in(ExamOrder::getStatus, ExamOrder.WAIT_COLLECT, ExamOrder.WAIT_EXAM, ExamOrder.COLLECTED, ExamOrder.RECEIVED);
        if (requestType != null && !requestType.isBlank()) w.eq(ExamOrder::getRequestType, requestType);
        if (from != null) w.ge(ExamOrder::getCreatedAt, from.atStartOfDay());
        if (to != null) w.lt(ExamOrder::getCreatedAt, to.plusDays(1).atStartOfDay());
        if ("ABNORMAL".equals(flag) || "CRITICAL".equals(flag)) {
            w.inSql(ExamOrder::getId, "SELECT order_id FROM exm_report WHERE withdrawn = 0 AND deleted = 0 AND "
                    + ("CRITICAL".equals(flag) ? "critical = 1" : "abnormal = 1"));
        }
        String k = keyword == null ? "" : keyword.trim();
        if (!k.isEmpty()) {
            PageQuery pq = new PageQuery();
            pq.setSize(50);
            List<Long> pids = patients.search(pq, k).records().stream().map(p -> p.id()).toList();
            w.and(x -> {
                x.eq(ExamOrder::getReqNo, k).or().eq(ExamOrder::getBarcode, k).or().eq(ExamOrder::getVisitNo, k);
                if (!pids.isEmpty()) x.or().in(ExamOrder::getPatientId, pids);
            });
        }
        w.orderByDesc(ExamOrder::getCreatedAt);
        Page<ExamOrder> p = o.orders.selectPage(q.toPage(), w);
        return PageResult.of(p, views.rows(p.getRecords()));
    }

    /**
     * 报告详情。visitId：医生站调用时传当前就诊，须是本人可看的就诊且为同一患者；
     * 其余调用须有报告查询权限并在数据范围内。
     */
    @Transactional
    public ExamViews.Detail detail(Long orderId, Long visitId) { return detail(orderId, visitId, null); }

    /** admissionId：住院医生 / 护士查看本病区患者的报告（按住院数据范围校验）。 */
    @Transactional
    public ExamViews.Detail detail(Long orderId, Long visitId, Long admissionId) {
        ExamOrder x = o.require(orderId);
        SessionUser u = CurrentUser.get();
        if (admissionId != null) {
            var ctx = admissions.orderContext(admissionId);
            if (!ctx.patientId().equals(x.getPatientId())) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        } else if (!u.has("exam:report") || visitId != null) {
            if (visitId == null) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
            DoctorVisitService.VisitContext v = visits.requireViewable(visitId);
            if (!v.patientId().equals(x.getPatientId())) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        } else {
            Set<Long> scope = scope();
            if (!scope.isEmpty() && !scope.contains(x.getDeptId())) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        }
        ExamReport r = o.reportOf(orderId);
        if (r != null && r.getViewedAt() == null && !Integer.valueOf(1).equals(r.getWithdrawn()) && u.staffId() != null
                && u.staffId().equals(x.getDoctorId())) {
            r.setViewedAt(LocalDateTime.now());
            o.reports.updateById(r);
        }
        return views.detail(x);
    }

    public ExamViews.OrderRow row(Long orderId) { return views.row(o.require(orderId)); }

    /**
     * 本次就诊 / 住院已出的检验检查报告（EMR-03 病历引用）：门诊按本人可看的就诊校验，住院按住院数据范围校验。
     * 撤回的报告订单状态不再是 REPORTED，不会列出。按出报告时间排序。
     */
    public List<ExamViews.Detail> encounterReports(Long visitId, Long admissionId) {
        LambdaQueryWrapper<ExamOrder> w = new LambdaQueryWrapper<ExamOrder>().eq(ExamOrder::getStatus, ExamOrder.REPORTED);
        if (admissionId != null) {
            admissions.orderContext(admissionId);
            w.eq(ExamOrder::getVisitType, "IPD").eq(ExamOrder::getVisitId, admissionId);
        } else if (visitId != null) {
            visits.requireViewable(visitId);
            w.ne(ExamOrder::getVisitType, "IPD").eq(ExamOrder::getVisitId, visitId);
        } else throw new BizException("error.validation", "visitId");
        w.orderByAsc(ExamOrder::getReportedAt);
        return o.orders.selectList(w).stream().map(views::detail).toList();
    }

    // ------------------------------------------------------------------ 接口对账（EXM-05）

    public record ReconStat(String target, long sent, long received, long reported, long pending, long overdue, long failed) {}

    public record Recon(LocalDate date, int labTimeoutHours, int examTimeoutHours, List<ReconStat> stats, List<ExamViews.OrderRow> overdue,
                        List<ExamViews.OrderRow> failed) {}

    /** 某日发送量、签收量、回传量；超时未回传与发送失败的清单（不限日期）。 */
    public Recon recon(LocalDate date) {
        LocalDate d = date == null ? LocalDate.now() : date;
        LocalDateTime a = d.atStartOfDay(), b = d.plusDays(1).atStartOfDay(), now = LocalDateTime.now();
        int labH = params.getInt("exm.labTimeoutHours", 4), examH = params.getInt("exm.examTimeoutHours", 24);
        List<ExamOrder> day = o.orders.selectList(new LambdaQueryWrapper<ExamOrder>().ge(ExamOrder::getSentAt, a).lt(ExamOrder::getSentAt, b));
        List<ExamOrder> open = o.orders.selectList(new LambdaQueryWrapper<ExamOrder>()
                .in(ExamOrder::getStatus, ExamOrder.COLLECTED, ExamOrder.WAIT_EXAM, ExamOrder.RECEIVED).isNotNull(ExamOrder::getSentAt));
        List<ExamOrder> overdue = open.stream().filter(x -> x.getSentAt().plusHours(ExamOrder.PACS.equals(x.getTarget()) ? examH : labH).isBefore(now))
                .sorted(Comparator.comparing(ExamOrder::getSentAt)).toList();
        List<ExamOrder> failed = o.orders.selectList(new LambdaQueryWrapper<ExamOrder>()
                .in(ExamOrder::getStatus, ExamOrder.COLLECTED, ExamOrder.WAIT_EXAM).isNull(ExamOrder::getSentAt).isNotNull(ExamOrder::getSendError));
        List<ReconStat> stats = new ArrayList<>();
        for (String t : List.of(ExamOrder.LIS, ExamOrder.PACS)) {
            List<ExamOrder> s = day.stream().filter(x -> t.equals(x.getTarget())).toList();
            stats.add(new ReconStat(t, s.size(),
                    s.stream().filter(x -> x.getReceivedAt() != null).count(),
                    s.stream().filter(x -> ExamOrder.REPORTED.equals(x.getStatus())).count(),
                    s.stream().filter(x -> Set.of(ExamOrder.COLLECTED, ExamOrder.WAIT_EXAM, ExamOrder.RECEIVED).contains(x.getStatus())).count(),
                    overdue.stream().filter(x -> t.equals(x.getTarget())).count(),
                    failed.stream().filter(x -> t.equals(x.getTarget())).count()));
        }
        return new Recon(d, labH, examH, stats, views.rows(overdue), views.rows(failed));
    }

    /** 向 LIS/PACS 查询并补取状态 / 报告。 */
    public ExamViews.Detail refetch(Long orderId) {
        ExamOrder x = o.require(orderId);
        ExamGateway.Event e = gateway.query(ExamDispatcher.target(x), x.getReqNo());
        if (e != null) events.onEvent(e);
        return views.detail(o.require(orderId));
    }

    /** 重发未送达的申请。 */
    public ExamViews.Detail resend(Long orderId) {
        ExamOrder x = o.require(orderId);
        if (!Set.of(ExamOrder.WAIT_EXAM, ExamOrder.COLLECTED).contains(x.getStatus()) || x.getSentAt() != null)
            throw new BizException("exam.notResendable", x.getReqNo());
        dispatcher.send(orderId);
        return views.detail(o.require(orderId));
    }

    private static Set<Long> scope() {
        SessionUser u = CurrentUser.getOrNull();
        return u == null || u.scopeDeptIds() == null ? Set.of() : u.scopeDeptIds();
    }
}

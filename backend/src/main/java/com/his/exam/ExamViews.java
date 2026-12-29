package com.his.exam;

import com.his.exam.ExamEntities.ExamOrder;
import com.his.exam.ExamEntities.ExamOrderItem;
import com.his.exam.ExamEntities.ExamReport;
import com.his.exam.ExamEntities.ExamResult;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.patient.Patient;
import com.his.patient.PatientService;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 执行单列表行与报告详情的组装。 */
@Component
public class ExamViews {
    private final ExamOrders o;
    private final PatientService patients;
    private final DeptService depts;

    public ExamViews(ExamOrders o, PatientService patients, DeptService depts) { this.o = o; this.patients = patients; this.depts = depts; }

    public record ItemVO(String itemCode, String itemName, String itemNameEn, String status) {}

    /** 列表行。abnormal / critical / unread 只对有效（未撤回）报告有意义。 */
    public record OrderRow(Long id, String reqNo, String requestType, String target, String status, Long patientId, String patientNo,
                           String patientName, String genderCode, LocalDate birthDate, String visitNo, Long deptId, String deptName,
                           String deptNameEn, String execDeptName, String execDeptNameEn, String doctorName, String specimen, String barcode,
                           List<ItemVO> items, LocalDateTime createdAt, LocalDateTime paidAt, LocalDateTime collectedAt, String collectorName,
                           LocalDateTime sentAt, String sendError, LocalDateTime receivedAt, LocalDateTime reportedAt, String rejectReason,
                           String revokeReason, String cancelReason, boolean abnormal, boolean critical, boolean unread) {}

    public record ResultVO(String itemCode, String code, String name, String nameEn, String value, String unit, String refRange,
                           String flag, boolean critical) {}

    public record ReportVO(String reportNo, String kind, String findings, String impression, String accessionNo, Integer imageCount,
                           boolean abnormal, boolean critical, String reporter, String verifier, LocalDateTime reportedAt, int revision,
                           boolean withdrawn, LocalDateTime viewedAt, List<ResultVO> results) {}

    public record Detail(OrderRow order, String clinicalNote, String diagnosisText, ReportVO report) {}

    public List<OrderRow> rows(List<ExamOrder> list) {
        if (list.isEmpty()) return List.of();
        List<Long> ids = list.stream().map(ExamOrder::getId).toList();
        Map<Long, List<ExamOrderItem>> its = o.itemsByOrder(ids);
        Map<Long, ExamReport> reps = o.reportsByOrder(ids);
        Map<Long, Patient> ps = patients.mapByIds(list.stream().map(ExamOrder::getPatientId).distinct().toList());
        Map<Long, Dept> dc = new HashMap<>();
        return list.stream().map(x -> row(x, its.getOrDefault(x.getId(), List.of()), reps.get(x.getId()), ps.get(x.getPatientId()), dc)).toList();
    }

    public OrderRow row(ExamOrder x) { return rows(List.of(x)).getFirst(); }

    private OrderRow row(ExamOrder x, List<ExamOrderItem> its, ExamReport r, Patient p, Map<Long, Dept> dc) {
        Dept d = dept(x.getDeptId(), dc), ed = dept(x.getExecDeptId(), dc);
        boolean live = r != null && !Integer.valueOf(1).equals(r.getWithdrawn());
        return new OrderRow(x.getId(), x.getReqNo(), x.getRequestType(), x.getTarget(), x.getStatus(), x.getPatientId(),
                p == null ? null : p.getPatientNo(), p == null ? null : p.getName(), p == null ? null : p.getGenderCode(),
                p == null ? null : p.getBirthDate(), x.getVisitNo(), x.getDeptId(), d == null ? null : d.getName(), d == null ? null : d.getNameEn(),
                ed == null ? null : ed.getName(), ed == null ? null : ed.getNameEn(), x.getDoctorName(), x.getSpecimen(), x.getBarcode(),
                its.stream().map(i -> new ItemVO(i.getItemCode(), i.getItemName(), i.getItemNameEn(), i.getStatus())).toList(),
                x.getCreatedAt(), x.getPaidAt(), x.getCollectedAt(), x.getCollectorName(), x.getSentAt(), x.getSendError(), x.getReceivedAt(),
                live ? x.getReportedAt() : null, x.getRejectReason(), x.getRevokeReason(), x.getCancelReason(),
                live && Integer.valueOf(1).equals(r.getAbnormal()), live && Integer.valueOf(1).equals(r.getCritical()), live && r.getViewedAt() == null);
    }

    private Dept dept(Long id, Map<Long, Dept> cache) {
        if (id == null) return null;
        return cache.computeIfAbsent(id, depts::get);
    }

    public Detail detail(ExamOrder x) {
        ExamReport r = o.reportOf(x.getId());
        ReportVO rv = null;
        if (r != null) {
            List<ResultVO> res = o.resultsOf(r.getId()).stream().map(ExamViews::result).toList();
            rv = new ReportVO(r.getReportNo(), r.getReportKind(), r.getFindings(), r.getImpression(), r.getAccessionNo(), r.getImageCount(),
                    Integer.valueOf(1).equals(r.getAbnormal()), Integer.valueOf(1).equals(r.getCritical()), r.getReporter(), r.getVerifier(),
                    r.getReportedAt(), r.getRevision(), Integer.valueOf(1).equals(r.getWithdrawn()), r.getViewedAt(), res);
        }
        return new Detail(row(x), x.getClinicalNote(), x.getDiagnosisText(), rv);
    }

    private static ResultVO result(ExamResult r) {
        return new ResultVO(r.getItemCode(), r.getCode(), r.getName(), r.getNameEn(), r.getValue(), r.getUnit(), r.getRefRange(), r.getFlag(),
                Integer.valueOf(1).equals(r.getCritical()));
    }
}

package com.his.ext.exam;

import com.his.ext.ExtInvoker;
import com.his.ext.ExtProperties;
import com.his.ext.ExtSystem;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * LIS/PACS 适配层（INT-04）：院内统一模型 ⇄ HL7 v2.5.1 报文。
 * 发出：ORM^O01 新开（NW）/ 撤销（CA），QRY^R02 按申请号查询；对方应答 ORR^O02 / ACK。
 * 收到（见 {@link ExamInbound}）：ORM^O01 状态变更（SC：IP 已签收·已检查，RJ 标本拒收；OC 对方撤销执行）、ORU^R01 报告。
 * 以后接真实厂商时只替换传输层（MLLP / HTTP）与少量字段映射；DICOM Worklist 由 PACS 按 ORM 生成，HIS 不直接对接。
 */
@Component
public class ExamGateway {
    public static final String HIS_APP = "HIS";
    private static final Set<String> TEXT_CODES = Set.of("FINDINGS", "IMPRESSION", "IMGCNT");
    private final ExtInvoker invoker;
    private final ExtProperties props;

    public ExamGateway(ExtInvoker invoker, ExtProperties props) { this.invoker = invoker; this.props = props; }

    // ------------------------------------------------------------------ 统一模型

    /** sex：1 男 / 2 女 / 其他未知（GB/T 2261.1）。 */
    public record Patient(String patientNo, String name, String sex, LocalDate birthDate) {}

    public record Item(String code, String name) {}

    /** 发给 LIS/PACS 的申请。requestType：LAB / EXAM / PATH；检验带标本条码。 */
    public record Order(ExtSystem target, String reqNo, String requestType, String barcode, String specimen, String specimenName,
                        Patient patient, String visitType, String visitNo, String deptCode, String deptName, String doctorCode,
                        String doctorName, String clinicalNote, String diagnosis, LocalDateTime orderedAt, List<Item> items) {}

    /** 检验结果。flag：空/N 正常，H/L 偏高偏低，HH/LL 危急，A 异常（定性）。 */
    public record Result(String itemCode, String code, String name, String nameEn, String value, String unit, String refRange,
                         String flag, boolean critical) {}

    /** kind：RESULT 结构化结果 / TEXT 文字报告。 */
    public record Report(String reportNo, String kind, String findings, String impression, String accessionNo, Integer imageCount,
                         boolean abnormal, boolean critical, String reporter, String verifier, LocalDateTime reportedAt,
                         boolean corrected, List<Result> results) {}

    /** type：RECEIVED 已签收·已检查 / REJECTED 标本拒收 / REVOKED 撤销执行 / REPORTED 已出报告。 */
    public record Event(ExtSystem source, String reqNo, String fillerNo, String type, String reason, LocalDateTime at, Report report) {}

    // ------------------------------------------------------------------ 发出

    /** 发送新申请，返回对方单号。同一申请号重复发送时对方以最新内容覆盖（未执行前）。 */
    public String send(Order o) {
        String ctrl = controlId();
        Hl7.Builder b = Hl7.message(HIS_APP, facility(), o.target().name(), receiver(o.target()), "ORM^O01", ctrl);
        patient(b, o.patient());
        b.seg("PV1").set(1, "1").set(2, "I".equals(o.visitType()) || "IPD".equals(o.visitType()) ? "I" : "O")
                .comp(3, o.deptCode(), "", "", "", "", "", "", "", o.deptName()).text(19, o.visitNo());
        b.seg("ORC").set(1, "NW").text(2, o.reqNo()).set(5, "SC").set(9, Hl7.ts(o.orderedAt())).comp(12, o.doctorCode(), o.doctorName());
        int i = 1;
        for (Item it : o.items()) {
            b.seg("OBR").set(1, String.valueOf(i++)).text(2, o.reqNo()).comp(4, it.code(), it.name(), "HIS").set(7, Hl7.ts(o.orderedAt()))
                    .text(13, o.clinicalNote()).comp(16, o.doctorCode(), o.doctorName()).set(24, o.requestType());
        }
        if (o.diagnosis() != null && !o.diagnosis().isBlank()) b.seg("DG1").set(1, "1").comp(3, "", o.diagnosis());
        if (o.barcode() != null) b.seg("SPM").set(1, "1").text(2, o.barcode()).comp(4, o.specimen(), o.specimenName());
        Hl7.Msg r = Hl7.parse(call(o.target(), "ORM^O01", o.reqNo(), ctrl, b.build()));
        Hl7.Parsed orc = r.first("ORC");
        return orc == null ? null : orc.get(3);
    }

    /** 撤销申请（退费、作废）。对方已执行时返回错误。 */
    public void cancel(ExtSystem target, String reqNo, String reason) {
        String ctrl = controlId();
        Hl7.Builder b = Hl7.message(HIS_APP, facility(), target.name(), receiver(target), "ORM^O01", ctrl);
        b.seg("ORC").set(1, "CA").text(2, reqNo).set(9, Hl7.ts(LocalDateTime.now())).comp(16, "", reason);
        call(target, "ORM^O01", reqNo, ctrl, b.build());
    }

    /** 按申请号查询对方当前状态（补取报告、对账用）；对方尚未处理返回 null。 */
    public Event query(ExtSystem target, String reqNo) {
        String ctrl = controlId();
        Hl7.Builder b = Hl7.message(HIS_APP, facility(), target.name(), receiver(target), "QRY^R02", ctrl);
        b.seg("QRD").set(1, Hl7.ts(LocalDateTime.now())).set(2, "R").set(3, "I").text(4, ctrl).set(7, "1^RD").text(8, reqNo).set(9, "RES");
        return decode(target, Hl7.parse(call(target, "QRY^R02", reqNo, ctrl, b.build())));
    }

    private String call(ExtSystem target, String code, String reqNo, String ctrl, String msg) {
        return invoker.call(new ExtInvoker.Call(target, code, "EXAM", reqNo, ctrl), msg, body -> {
            Hl7.Msg m = Hl7.parse(body);
            Hl7.Parsed msa = m.first("MSA");
            if (msa == null) return new ExtInvoker.Verdict(false, "NO_MSA", "应答缺少 MSA 段");
            if (!"AA".equals(msa.get(1)) && !"CA".equals(msa.get(1))) return new ExtInvoker.Verdict(false, msa.get(1), msa.get(3));
            return ExtInvoker.Verdict.success();
        });
    }

    private static void patient(Hl7.Builder b, Patient p) {
        String sex = "1".equals(p.sex()) ? "M" : "2".equals(p.sex()) ? "F" : "U";
        b.seg("PID").set(1, "1").comp(3, p.patientNo(), "", "", "HIS", "MR").text(5, p.name()).set(7, Hl7.dt(p.birthDate())).set(8, sex);
    }

    private String facility() { return props.insurance() == null ? "" : props.insurance().fixmedinsCode(); }

    private static String receiver(ExtSystem s) { return s == ExtSystem.LIS ? "LAB" : "RAD"; }

    private static String controlId() { return UUID.randomUUID().toString().replace("-", "").substring(0, 20); }

    // ------------------------------------------------------------------ 解析对方消息

    /** 把 LIS/PACS 的状态 / 报告消息转为统一事件；不是状态或报告（如对方仅确认收到）返回 null。 */
    public static Event decode(ExtSystem source, Hl7.Msg m) {
        String type = m.type();
        Hl7.Parsed orc = m.first("ORC");
        if (orc == null) return null;
        String reqNo = orc.get(2), filler = orc.get(3);
        LocalDateTime at = Hl7.parseTs(orc.get(9));
        if (type.startsWith("ORU")) return new Event(source, reqNo, filler, "REPORTED", null, at, report(m, filler));
        if (!type.startsWith("ORM")) return null;
        String control = orc.get(1), status = orc.get(5), reason = orc.comp(16, 2);
        if ("OC".equals(control)) return new Event(source, reqNo, filler, "REVOKED", reason, at, null);
        if ("SC".equals(control) && "IP".equals(status)) return new Event(source, reqNo, filler, "RECEIVED", null, at, null);
        if ("SC".equals(control) && "RJ".equals(status)) return new Event(source, reqNo, filler, "REJECTED", reason, at, null);
        return null;
    }

    private static Report report(Hl7.Msg m, String filler) {
        String reportNo = null, reporter = null, verifier = null, findings = null, impression = null, curItem = null;
        LocalDateTime reportedAt = null;
        boolean corrected = false, abnormal = false, critical = false, text = false;
        Integer images = null;
        List<Result> results = new ArrayList<>();
        for (Hl7.Parsed s : m.segments) {
            if ("OBR".equals(s.name)) {
                curItem = s.get(4);
                if (reportNo == null) reportNo = s.get(20);
                if (reportedAt == null) reportedAt = Hl7.parseTs(s.get(22));
                if ("C".equals(s.get(25))) corrected = true;
                if (reporter == null && !s.comp(32, 2).isEmpty()) reporter = s.comp(32, 2);
                if (verifier == null && !s.comp(33, 2).isEmpty()) verifier = s.comp(33, 2);
            } else if ("OBX".equals(s.name)) {
                String code = s.comp(3, 1), flag = s.get(8);
                if (TEXT_CODES.contains(code)) {
                    text = true;
                    if ("FINDINGS".equals(code)) findings = s.text(5);
                    else if ("IMPRESSION".equals(code)) {
                        impression = s.text(5);
                        if ("A".equals(flag) || "AA".equals(flag)) abnormal = true;
                        if ("AA".equals(flag)) critical = true;
                    } else {
                        try { images = Integer.valueOf(s.get(5)); } catch (NumberFormatException ignored) { }
                    }
                    continue;
                }
                boolean crit = "HH".equals(flag) || "LL".equals(flag) || "AA".equals(flag);
                if (!flag.isEmpty() && !"N".equals(flag)) abnormal = true;
                if (crit) critical = true;
                results.add(new Result(curItem, code, s.comp(3, 2), blank(s.comp(3, 5)), s.text(5), blank(s.get(6)), blank(s.get(7)),
                        blank(flag), crit));
            }
        }
        if (reportNo == null || reportNo.isBlank()) reportNo = filler;
        return new Report(reportNo, text ? "TEXT" : "RESULT", findings, impression, text ? filler : null, images, abnormal, critical,
                reporter, verifier, reportedAt == null ? LocalDateTime.now() : reportedAt, corrected, results);
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s; }
}

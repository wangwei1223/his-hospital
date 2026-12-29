package com.his.nursing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.ipd.AdmissionService;
import com.his.ipd.IpdEntities.Admission;
import com.his.nursing.NursingEntities.NursingRecord;
import com.his.nursing.NursingEntities.Vital;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 护理文书（IPD-07）：体温单（生命体征测量记录，自动绘制曲线）和一般护理记录单。
 * 入院评估、Braden / Morse / 疼痛等评估量表在 1D 阶段。
 */
@Service
public class NursingService {
    private static final Set<String> TEMP_SITES = Set.of("AXILLA", "ORAL", "RECTAL", "EAR");
    private static final Set<String> EVENTS = Set.of("ADMIT", "TRANSFER_IN", "SURGERY", "DELIVERY", "DISCHARGE", "DEATH", "OUT", "REFUSED");
    private static final Set<String> CONSCIOUSNESS = Set.of("CLEAR", "DROWSY", "CONFUSED", "STUPOR", "COMA");
    private static final int EDIT_HOURS = 24;

    private final NursingEntities.VitalMapper vitals;
    private final NursingEntities.NursingRecordMapper records;
    private final AdmissionService admissions;
    private final StaffService staff;

    public NursingService(NursingEntities.VitalMapper vitals, NursingEntities.NursingRecordMapper records, AdmissionService admissions,
                          StaffService staff) {
        this.vitals = vitals; this.records = records; this.admissions = admissions; this.staff = staff;
    }

    // ------------------------------------------------------------------ 数据结构

    public record VitalForm(LocalDateTime measureAt, BigDecimal temperature, String tempSite, BigDecimal tempRetest, Integer pulse,
                            Integer heartRate, Integer respiration, Integer bpSys, Integer bpDia, Integer spo2, Integer painScore,
                            BigDecimal weight, BigDecimal height, Integer intakeMl, Integer outputMl, Integer urineMl, String stool,
                            String event, String remark) {}

    public record VitalVO(Long id, Long admissionId, LocalDateTime measureAt, BigDecimal temperature, String tempSite, BigDecimal tempRetest,
                          Integer pulse, Integer heartRate, Integer respiration, Integer bpSys, Integer bpDia, Integer spo2, Integer painScore,
                          BigDecimal weight, BigDecimal height, Integer intakeMl, Integer outputMl, Integer urineMl, String stool, String event,
                          String remark, String recorderName, LocalDateTime createdAt) {}

    /** 体温单：住院信息 + 区间内的测量记录。 */
    public record VitalChart(AdmissionService.AdmissionVO admission, LocalDate from, LocalDate to, List<VitalVO> vitals) {}

    /** 病区批量录入：某个时间点每位在科患者一行（已有记录带出来）。 */
    public record WardRow(AdmissionService.AdmissionVO admission, VitalVO vital) {}
    public record BatchRow(Long admissionId, VitalForm vital) {}
    public record BatchForm(Long wardId, LocalDateTime measureAt, List<BatchRow> rows) {}

    public record RecordForm(LocalDateTime recordAt, BigDecimal temperature, Integer pulse, Integer respiration, Integer bpSys, Integer bpDia,
                             Integer spo2, String consciousness, Integer intakeMl, Integer outputMl, String content) {}

    public record RecordVO(Long id, Long admissionId, LocalDateTime recordAt, BigDecimal temperature, Integer pulse, Integer respiration,
                           Integer bpSys, Integer bpDia, Integer spo2, String consciousness, Integer intakeMl, Integer outputMl, String content,
                           Long nurseId, String nurseName, String status, String voidReason, String voidedName, LocalDateTime voidedAt,
                           LocalDateTime createdAt, boolean editable) {}

    // ------------------------------------------------------------------ 体温单

    public VitalChart chart(Long admissionId, LocalDate from, LocalDate to) {
        admissions.orderContext(admissionId);
        AdmissionService.AdmissionVO a = admissions.view(admissionId);
        LocalDate start = from != null ? from : (a.wardInAt() != null ? a.wardInAt() : a.admittedAt()).toLocalDate();
        LocalDate end = to != null ? to : start.plusDays(6);
        if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) > 62) throw new BizException("nur.rangeInvalid");
        List<VitalVO> list = vitals.selectList(new LambdaQueryWrapper<Vital>().eq(Vital::getAdmissionId, admissionId)
                .ge(Vital::getMeasureAt, start.atStartOfDay()).lt(Vital::getMeasureAt, end.plusDays(1).atStartOfDay())
                .orderByAsc(Vital::getMeasureAt)).stream().map(NursingService::toVO).toList();
        return new VitalChart(a, start, end, list);
    }

    @Transactional
    public VitalVO createVital(Long admissionId, VitalForm f) {
        AdmissionService.OrderContext ctx = writable(admissionId);
        Vital v = new Vital();
        v.setAdmissionId(ctx.id());
        v.setPatientId(ctx.patientId());
        v.setWardId(ctx.wardId());
        apply(v, f);
        if (vitals.selectCount(new LambdaQueryWrapper<Vital>().eq(Vital::getAdmissionId, admissionId).eq(Vital::getMeasureAt, v.getMeasureAt())) > 0)
            throw new BizException("nur.vitalExists");
        Staff me = me();
        v.setRecorderId(me.getId());
        v.setRecorderName(me.getName());
        vitals.insert(v);
        return toVO(vitals.selectById(v.getId()));
    }

    @Transactional
    public VitalVO updateVital(Long id, VitalForm f) {
        Vital v = vital(id);
        writable(v.getAdmissionId());
        LocalDateTime old = v.getMeasureAt();
        apply(v, f);
        if (!v.getMeasureAt().equals(old) && vitals.selectCount(new LambdaQueryWrapper<Vital>().eq(Vital::getAdmissionId, v.getAdmissionId())
                .eq(Vital::getMeasureAt, v.getMeasureAt()).ne(Vital::getId, id)) > 0) throw new BizException("nur.vitalExists");
        Staff me = me();
        v.setRecorderId(me.getId());
        v.setRecorderName(me.getName());
        if (vitals.updateById(v) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(vitals.selectById(id));
    }

    @Transactional
    public void deleteVital(Long id) {
        Vital v = vital(id);
        writable(v.getAdmissionId());
        vitals.deleteById(id);
    }

    /** 病区某时间点的批量录入表：在科患者（按床号）+ 该时间点已有记录。 */
    public List<WardRow> wardSheet(Long wardId, LocalDateTime measureAt) {
        admissions.checkWardAccess(wardId);
        LocalDateTime at = slot(measureAt);
        List<AdmissionService.AdmissionVO> inWard = admissions.inWard(wardId);
        Map<Long, Vital> have = inWard.isEmpty() ? Map.of() : vitals.selectList(new LambdaQueryWrapper<Vital>()
                .in(Vital::getAdmissionId, inWard.stream().map(AdmissionService.AdmissionVO::id).toList()).eq(Vital::getMeasureAt, at))
                .stream().collect(Collectors.toMap(Vital::getAdmissionId, Function.identity(), (a, b) -> a));
        return inWard.stream().map(a -> new WardRow(a, have.containsKey(a.id()) ? toVO(have.get(a.id())) : null)).toList();
    }

    /** 批量保存：同一患者同一时间点已有记录的更新，没有的新增；整行为空的跳过。 */
    @Transactional
    public int batch(BatchForm f) {
        if (f == null || f.wardId() == null || f.measureAt() == null) throw new BizException("nur.measureAtRequired");
        admissions.checkWardAccess(f.wardId());
        LocalDateTime at = slot(f.measureAt());
        Staff me = me();
        int n = 0;
        for (BatchRow r : f.rows() == null ? List.<BatchRow>of() : f.rows()) {
            if (r.vital() == null || empty(r.vital())) continue;
            AdmissionService.OrderContext ctx = writable(r.admissionId());
            if (!f.wardId().equals(ctx.wardId())) throw new BizException("ipd.wardOutOfScope");
            VitalForm vf = r.vital();
            VitalForm withTime = new VitalForm(at, vf.temperature(), vf.tempSite(), vf.tempRetest(), vf.pulse(), vf.heartRate(), vf.respiration(),
                    vf.bpSys(), vf.bpDia(), vf.spo2(), vf.painScore(), vf.weight(), vf.height(), vf.intakeMl(), vf.outputMl(), vf.urineMl(),
                    vf.stool(), vf.event(), vf.remark());
            Vital v = vitals.selectOne(new LambdaQueryWrapper<Vital>().eq(Vital::getAdmissionId, ctx.id()).eq(Vital::getMeasureAt, at).last("LIMIT 1"));
            boolean isNew = v == null;
            if (isNew) {
                v = new Vital();
                v.setAdmissionId(ctx.id());
                v.setPatientId(ctx.patientId());
                v.setWardId(ctx.wardId());
            }
            apply(v, withTime);
            v.setRecorderId(me.getId());
            v.setRecorderName(me.getName());
            if (isNew) vitals.insert(v);
            else if (vitals.updateById(v) != 1) throw new BizException("error.concurrentUpdate");
            n++;
        }
        return n;
    }

    // ------------------------------------------------------------------ 一般护理记录

    public List<RecordVO> records(Long admissionId, boolean includeVoided) {
        admissions.orderContext(admissionId);
        LambdaQueryWrapper<NursingRecord> w = new LambdaQueryWrapper<NursingRecord>().eq(NursingRecord::getAdmissionId, admissionId)
                .orderByAsc(NursingRecord::getRecordAt).orderByAsc(NursingRecord::getCreatedAt);
        if (!includeVoided) w.eq(NursingRecord::getStatus, NursingRecord.NORMAL);
        Long sid = CurrentUser.get().staffId();
        return records.selectList(w).stream().map(r -> toVO(r, sid)).toList();
    }

    @Transactional
    public RecordVO createRecord(Long admissionId, RecordForm f) {
        AdmissionService.OrderContext ctx = writable(admissionId);
        Staff me = me();
        NursingRecord r = new NursingRecord();
        r.setAdmissionId(ctx.id());
        r.setPatientId(ctx.patientId());
        r.setWardId(ctx.wardId());
        apply(r, f);
        r.setNurseId(me.getId());
        r.setNurseName(me.getName());
        r.setStatus(NursingRecord.NORMAL);
        records.insert(r);
        return toVO(records.selectById(r.getId()), me.getId());
    }

    /** 记录人本人 24 小时内可修改。 */
    @Transactional
    public RecordVO updateRecord(Long id, RecordForm f) {
        NursingRecord r = record(id);
        writable(r.getAdmissionId());
        Staff me = me();
        if (!editable(r, me.getId())) throw new BizException("nur.recordNotEditable", EDIT_HOURS);
        apply(r, f);
        if (records.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(records.selectById(id), me.getId());
    }

    /** 作废（保留原文，打印时不出现）。 */
    @Transactional
    public RecordVO voidRecord(Long id, String reason) {
        NursingRecord r = record(id);
        writable(r.getAdmissionId());
        String why = reason == null ? null : reason.trim();
        if (why == null || why.isEmpty()) throw new BizException("ipo.reasonRequired");
        if (why.length() > 200) why = why.substring(0, 200);
        if (!NursingRecord.NORMAL.equals(r.getStatus())) throw new BizException("nur.recordVoided");
        Staff me = me();
        r.setStatus(NursingRecord.VOIDED);
        r.setVoidReason(why);
        r.setVoidedBy(me.getId());
        r.setVoidedName(me.getName());
        r.setVoidedAt(LocalDateTime.now());
        if (records.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(records.selectById(id), me.getId());
    }

    // ------------------------------------------------------------------ 内部

    /** 在科或已出院待结算的患者可以录入（出院当天补录）。 */
    private AdmissionService.OrderContext writable(Long admissionId) {
        if (admissionId == null) throw BizException.notFound("admission");
        AdmissionService.OrderContext ctx = admissions.orderContext(admissionId);
        if (!Admission.IN_WARD.equals(ctx.status()) && !Admission.DISCHARGED.equals(ctx.status()))
            throw new BizException("nur.notWritable", ctx.admissionNo());
        return ctx;
    }

    private static LocalDateTime slot(LocalDateTime t) { return t.truncatedTo(ChronoUnit.MINUTES); }

    private static boolean empty(VitalForm f) {
        return f.temperature() == null && f.pulse() == null && f.heartRate() == null && f.respiration() == null && f.bpSys() == null
                && f.bpDia() == null && f.spo2() == null && f.painScore() == null && f.weight() == null && f.height() == null
                && f.intakeMl() == null && f.outputMl() == null && f.urineMl() == null && blank(f.stool()) && blank(f.event())
                && f.tempRetest() == null && blank(f.remark());
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    private void apply(Vital v, VitalForm f) {
        if (f == null || f.measureAt() == null) throw new BizException("nur.measureAtRequired");
        if (f.measureAt().isAfter(LocalDateTime.now().plusMinutes(10))) throw new BizException("nur.futureTime");
        if (empty(f)) throw new BizException("nur.vitalEmpty");
        range("temperature", f.temperature(), 34, 43);
        range("tempRetest", f.tempRetest(), 34, 43);
        range("pulse", f.pulse(), 20, 250);
        range("heartRate", f.heartRate(), 20, 250);
        range("respiration", f.respiration(), 5, 80);
        range("bpSys", f.bpSys(), 30, 300);
        range("bpDia", f.bpDia(), 20, 200);
        range("spo2", f.spo2(), 50, 100);
        range("painScore", f.painScore(), 0, 10);
        range("weight", f.weight(), 0.5, 300);
        range("height", f.height(), 20, 250);
        range("intakeMl", f.intakeMl(), 0, 20000);
        range("outputMl", f.outputMl(), 0, 20000);
        range("urineMl", f.urineMl(), 0, 20000);
        if ((f.bpSys() == null) != (f.bpDia() == null)) throw new BizException("nur.bpPair");
        if (f.bpSys() != null && f.bpSys() <= f.bpDia()) throw new BizException("nur.bpOrder");
        if (f.tempSite() != null && !f.tempSite().isBlank() && !TEMP_SITES.contains(f.tempSite())) throw new BizException("nur.badValue", "tempSite");
        if (f.event() != null && !f.event().isBlank() && !EVENTS.contains(f.event())) throw new BizException("nur.badValue", "event");
        if (f.stool() != null && f.stool().length() > 10) throw new BizException("nur.badValue", "stool");
        v.setMeasureAt(slot(f.measureAt()));
        v.setTemperature(f.temperature());
        v.setTempSite(f.temperature() == null ? null : blank(f.tempSite()) ? "AXILLA" : f.tempSite());
        v.setTempRetest(f.tempRetest());
        v.setPulse(f.pulse());
        v.setHeartRate(f.heartRate());
        v.setRespiration(f.respiration());
        v.setBpSys(f.bpSys());
        v.setBpDia(f.bpDia());
        v.setSpo2(f.spo2());
        v.setPainScore(f.painScore());
        v.setWeight(f.weight());
        v.setHeight(f.height());
        v.setIntakeMl(f.intakeMl());
        v.setOutputMl(f.outputMl());
        v.setUrineMl(f.urineMl());
        v.setStool(blank(f.stool()) ? null : f.stool().trim());
        v.setEvent(blank(f.event()) ? null : f.event());
        v.setRemark(blank(f.remark()) ? null : f.remark().trim().length() > 200 ? f.remark().trim().substring(0, 200) : f.remark().trim());
    }

    private void apply(NursingRecord r, RecordForm f) {
        if (f == null || f.recordAt() == null) throw new BizException("nur.recordAtRequired");
        if (f.recordAt().isAfter(LocalDateTime.now().plusMinutes(10))) throw new BizException("nur.futureTime");
        String c = f.content() == null ? "" : f.content().trim();
        if (c.isEmpty()) throw new BizException("nur.contentRequired");
        if (c.length() > 2000) throw new BizException("nur.contentTooLong", 2000);
        range("temperature", f.temperature(), 34, 43);
        range("pulse", f.pulse(), 20, 250);
        range("respiration", f.respiration(), 5, 80);
        range("bpSys", f.bpSys(), 30, 300);
        range("bpDia", f.bpDia(), 20, 200);
        range("spo2", f.spo2(), 50, 100);
        range("intakeMl", f.intakeMl(), 0, 20000);
        range("outputMl", f.outputMl(), 0, 20000);
        if ((f.bpSys() == null) != (f.bpDia() == null)) throw new BizException("nur.bpPair");
        if (f.bpSys() != null && f.bpSys() <= f.bpDia()) throw new BizException("nur.bpOrder");
        if (f.consciousness() != null && !f.consciousness().isBlank() && !CONSCIOUSNESS.contains(f.consciousness()))
            throw new BizException("nur.badValue", "consciousness");
        r.setRecordAt(slot(f.recordAt()));
        r.setTemperature(f.temperature());
        r.setPulse(f.pulse());
        r.setRespiration(f.respiration());
        r.setBpSys(f.bpSys());
        r.setBpDia(f.bpDia());
        r.setSpo2(f.spo2());
        r.setConsciousness(blank(f.consciousness()) ? null : f.consciousness());
        r.setIntakeMl(f.intakeMl());
        r.setOutputMl(f.outputMl());
        r.setContent(c);
    }

    /** 超出合理范围（每个字段一条提示，带范围）。 */
    static void range(String field, Number v, double min, double max) {
        if (v == null) return;
        double d = v.doubleValue();
        if (d < min || d > max) throw new BizException("nur.range." + field, fmt(min), fmt(max));
    }

    private static String fmt(double d) { return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d); }

    private static boolean editable(NursingRecord r, Long staffId) {
        return NursingRecord.NORMAL.equals(r.getStatus()) && staffId != null && staffId.equals(r.getNurseId())
                && r.getCreatedAt() != null && r.getCreatedAt().isAfter(LocalDateTime.now().minusHours(EDIT_HOURS));
    }

    private Vital vital(Long id) {
        Vital v = vitals.selectById(id);
        if (v == null) throw BizException.notFound("vital");
        return v;
    }

    private NursingRecord record(Long id) {
        NursingRecord r = records.selectById(id);
        if (r == null) throw BizException.notFound("record");
        return r;
    }

    private Staff me() {
        Long sid = CurrentUser.get().staffId();
        if (sid == null) throw new BizException(HttpStatus.FORBIDDEN, "opd.notDoctor");
        return staff.get(sid);
    }

    private static VitalVO toVO(Vital v) {
        return new VitalVO(v.getId(), v.getAdmissionId(), v.getMeasureAt(), v.getTemperature(), v.getTempSite(), v.getTempRetest(), v.getPulse(),
                v.getHeartRate(), v.getRespiration(), v.getBpSys(), v.getBpDia(), v.getSpo2(), v.getPainScore(), v.getWeight(), v.getHeight(),
                v.getIntakeMl(), v.getOutputMl(), v.getUrineMl(), v.getStool(), v.getEvent(), v.getRemark(), v.getRecorderName(), v.getCreatedAt());
    }

    private static RecordVO toVO(NursingRecord r, Long staffId) {
        return new RecordVO(r.getId(), r.getAdmissionId(), r.getRecordAt(), r.getTemperature(), r.getPulse(), r.getRespiration(), r.getBpSys(),
                r.getBpDia(), r.getSpo2(), r.getConsciousness(), r.getIntakeMl(), r.getOutputMl(), r.getContent(), r.getNurseId(), r.getNurseName(),
                r.getStatus(), r.getVoidReason(), r.getVoidedName(), r.getVoidedAt(), r.getCreatedAt(), editable(r, staffId));
    }
}

package com.his.opd;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.billing.Settlement;
import com.his.billing.SettlementService;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.common.util.Masking;
import com.his.ext.ExtCallException;
import com.his.ext.insurance.InsuranceClient;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.patient.Patient;
import com.his.patient.PatientDtos;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.system.service.ParamService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

/**
 * 预约与挂号（OPD-02 预约、OPD-03 挂号退号）。
 * <ul>
 *   <li>预约：占号不收费（BOOKED）；就诊当天到窗口取号缴费后转为已挂号。</li>
 *   <li>挂号：占号 → 待缴费（PAYING）→ 缴费成功（REGISTERED，分配就诊序号）。</li>
 *   <li>取消缴费 / 超时未付：直接挂号的释放号源；由预约转来的回到已预约。</li>
 *   <li>退号：全额退费后释放号源。</li>
 * </ul>
 * 医保挂号：1101 查询参保信息 → 2201 门诊挂号 → 收费模块 2204/2206/2207；撤销时 2202。外部接口均在事务之外调用。
 */
@Slf4j
@Service
public class RegistrationService {
    public static final String BIZ_TYPE = "REGISTER";
    private static final Set<String> ACTIVE = Set.of(Visit.BOOKED, Visit.PAYING, Visit.REGISTERED, Visit.WAITING, Visit.CALLED, Visit.MISSED,
            Visit.IN_PROGRESS);
    /** 医生尚未接诊、可以退号的状态。 */
    static final Set<String> NOT_SEEN = Set.of(Visit.REGISTERED, Visit.WAITING, Visit.CALLED, Visit.MISSED);
    private static final Set<String> CERT_TYPES = Set.of("01", "02", "03");

    private final OpdMappers.VisitMapper visits;
    private final ScheduleService schedules;
    private final SettlementService settlements;
    private final PatientService patients;
    private final DeptService depts;
    private final StaffService staff;
    private final InsuranceClient ins;
    private final SeqService seq;
    private final ParamService params;
    private final SmCrypto crypto;
    private final TransactionTemplate tx;

    public RegistrationService(OpdMappers.VisitMapper visits, ScheduleService schedules, SettlementService settlements,
                               PatientService patients, DeptService depts, StaffService staff, InsuranceClient ins, SeqService seq,
                               ParamService params, SmCrypto crypto, PlatformTransactionManager tm) {
        this.visits = visits; this.schedules = schedules; this.settlements = settlements; this.patients = patients;
        this.depts = depts; this.staff = staff; this.ins = ins; this.seq = seq; this.params = params; this.crypto = crypto;
        this.tx = new TransactionTemplate(tm);
    }

    // ------------------------------------------------------------------ 数据结构

    /** 医保挂号信息：先用 1101 查到 psnNo、险种。certNo 为空且凭证类型为身份证时使用档案中的身份证号。 */
    public record InsForm(String certType, String certNo, String psnNo, String insutype) {}

    /** @param settleType SELF 自费 / INSURANCE 医保 */
    public record RegisterForm(Long patientId, Long slotId, String settleType, InsForm ins, String remark) {}

    /** @param source WINDOW 窗口 / PHONE 电话 */
    public record BookForm(Long patientId, Long slotId, String source, String remark) {}

    public record CheckInForm(String settleType, InsForm ins) {}

    public record ReasonForm(String reason) {}

    public record InsPersonForm(Long patientId, String certType, String certNo) {}

    public record InsPersonVO(String psnNo, String psnName, String gend, LocalDate brdy, String certnoMasked,
                              List<InsuranceClient.Insu> insuinfo, boolean nameMatches) {}

    public record VisitVO(Long id, String visitNo, Long patientId, String patientNo, String patientName, String genderCode,
                          LocalDate birthDate, String age, Long deptId, String deptName, String deptNameEn, String deptLocation,
                          Long doctorId, String doctorName, String doctorNameEn, Long scheduleId, Long slotId, LocalDate visitDate,
                          String period, LocalTime slotStart, LocalTime slotEnd, Integer queueNo, String clinicType, String status,
                          String source, boolean booked, LocalDateTime bookedAt, LocalDateTime registeredAt, LocalDateTime cancelledAt,
                          String cancelReason, String settleType, Long settlementId, String settleStatus, BigDecimal totalAmount,
                          BigDecimal selfPay, String insPsnNo, String remark, LocalDateTime createdAt) {}

    public record RegResult(VisitVO visit, SettlementService.SettlementVO settlement) {}

    // ------------------------------------------------------------------ 医保人员查询

    public InsPersonVO insPerson(InsPersonForm f) {
        Patient p = activePatient(f.patientId());
        String type = f.certType() == null ? "02" : f.certType();
        if (!CERT_TYPES.contains(type)) throw new BizException("error.validation", "certType");
        String no = certNo(p, type, f.certNo());
        InsuranceClient.PersonInfo r = ins.queryPerson(new InsuranceClient.PersonQuery(type, no, "03".equals(type) ? no : null, null), p.getPatientNo());
        return new InsPersonVO(r.psnNo(), r.psnName(), r.gend(), r.brdy(), Masking.idNo(r.certno()), r.insuinfo(),
                r.psnName() != null && r.psnName().equals(p.getName()));
    }

    private String certNo(Patient p, String type, String given) {
        if (given != null && !given.isBlank()) return given.trim();
        if ("02".equals(type) && "01".equals(p.getIdTypeCode()) && p.getIdNoEnc() != null) return crypto.decrypt(p.getIdNoEnc());
        throw new BizException("opd.certNoRequired");
    }

    // ------------------------------------------------------------------ 预约

    public VisitVO book(BookForm f) {
        Patient p = activePatient(f.patientId());
        Slot slot = schedules.slot(f.slotId());
        Schedule s = openSchedule(slot.getScheduleId());
        LocalDate today = LocalDate.now();
        int days = params.getInt("opd.bookDays", 7);
        if (s.getWorkDate().isBefore(today) || !s.getWorkDate().isBefore(today.plusDays(days))) throw new BizException("opd.outOfBookingWindow", days);
        if (s.getWorkDate().equals(today) && !slot.getEndTime().isAfter(LocalTime.now())) throw new BizException("opd.slotPassed");
        String source = f.source() == null ? "WINDOW" : f.source();
        if (!Set.of("WINDOW", "PHONE").contains(source)) throw new BizException("error.validation", "source");
        Visit v = tx.execute(st -> {
            noDuplicate(p.getId(), s.getId());
            schedules.take(slot.getId());
            Visit x = newVisit(p, s, slot, Visit.BOOKED, source);
            x.setBooked(1);
            x.setBookedAt(LocalDateTime.now());
            x.setBookedBy(CurrentUser.idOrNull());
            x.setRemark(trim(f.remark()));
            visits.insert(x);
            return x;
        });
        return view(v.getId());
    }

    public VisitVO cancelBooking(Long id, String reason) {
        tx.executeWithoutResult(st -> {
            Visit v = visit(id);
            if (!Visit.BOOKED.equals(v.getStatus())) throw new BizException("opd.notBooked");
            v.setStatus(Visit.CANCELLED);
            v.setCancelledAt(LocalDateTime.now());
            v.setCancelledBy(CurrentUser.idOrNull());
            v.setCancelReason(trim(reason));
            save(v);
            schedules.release(v.getSlotId());
        });
        return view(id);
    }

    // ------------------------------------------------------------------ 挂号

    /** 当天挂号：占号并生成待缴费单，返回结算单供收费。 */
    public RegResult register(RegisterForm f) {
        Patient p = activePatient(f.patientId());
        Slot slot = schedules.slot(f.slotId());
        Schedule s = openSchedule(slot.getScheduleId());
        if (!s.getWorkDate().equals(LocalDate.now())) throw new BizException("opd.registerTodayOnly");
        if (!slot.getEndTime().isAfter(LocalTime.now()) && !"EMERGENCY".equals(s.getClinicType())) throw new BizException("opd.slotPassed");
        InsInfo insInfo = insInfo(p, f.settleType(), f.ins());
        Visit v = tx.execute(st -> {
            noDuplicate(p.getId(), s.getId());
            schedules.take(slot.getId());
            Visit x = newVisit(p, s, slot, Visit.PAYING, "WINDOW");
            x.setBooked(0);
            x.setRemark(trim(f.remark()));
            visits.insert(x);
            return x;
        });
        return startPayment(v.getId(), insInfo);
    }

    /** 预约取号：就诊当天把预约转为挂号缴费。 */
    public RegResult checkIn(Long id, CheckInForm f) {
        Visit v0 = visit(id);
        Patient p = activePatient(v0.getPatientId());
        if (!Visit.BOOKED.equals(v0.getStatus())) throw new BizException("opd.notBooked");
        if (!v0.getVisitDate().equals(LocalDate.now())) throw new BizException("opd.checkInTodayOnly");
        openSchedule(v0.getScheduleId());
        InsInfo insInfo = insInfo(p, f == null ? null : f.settleType(), f == null ? null : f.ins());
        tx.executeWithoutResult(st -> {
            Visit v = visit(id);
            if (!Visit.BOOKED.equals(v.getStatus())) throw new BizException("opd.notBooked");
            v.setStatus(Visit.PAYING);
            save(v);
        });
        return startPayment(id, insInfo);
    }

    private record InsInfo(String certType, String certNo, String psnNo, String insutype) {}

    private InsInfo insInfo(Patient p, String settleType, InsForm f) {
        String type = settleType == null ? Settlement.SELF : settleType;
        if (Settlement.SELF.equals(type)) return null;
        if (!Settlement.INSURANCE.equals(type)) throw new BizException("error.validation", "settleType");
        if (f == null || f.psnNo() == null || f.psnNo().isBlank() || f.insutype() == null || f.insutype().isBlank())
            throw new BizException("opd.insPersonRequired");
        String certType = f.certType() == null ? "02" : f.certType();
        if (!CERT_TYPES.contains(certType)) throw new BizException("error.validation", "certType");
        return new InsInfo(certType, certNo(p, certType, f.certNo()), f.psnNo().trim(), f.insutype().trim());
    }

    /** 医保挂号（2201）并生成待缴费单；任一步失败都撤回到缴费前的状态。 */
    private RegResult startPayment(Long id, InsInfo insInfo) {
        Visit v = visit(id);
        SettlementService.InsContext ctx = null;
        try {
            if (insInfo != null) {
                Dept d = depts.get(v.getDeptId());
                Staff doc = v.getDoctorId() == null ? null : staff.get(v.getDoctorId());
                InsuranceClient.RegisterResult r = ins.register(new InsuranceClient.OtpRegister(insInfo.psnNo(), insInfo.insutype(),
                        insInfo.certType(), insInfo.certNo(), v.getVisitNo(), doc == null ? null : doc.getCode(), doc == null ? null : doc.getName(),
                        d.getCode(), d.getName(), LocalDateTime.now()));
                ctx = new SettlementService.InsContext(insInfo.psnNo(), insInfo.insutype(), r.mdtrtId(), insInfo.certType(), insInfo.certNo());
                SettlementService.InsContext c = ctx;
                tx.executeWithoutResult(st -> {
                    Visit x = visit(id);
                    x.setSettleType(Settlement.INSURANCE);
                    x.setInsPsnNo(c.psnNo());
                    x.setInsInsutype(c.insutype());
                    x.setInsMdtrtId(c.mdtrtId());
                    x.setInsCertType(c.certType());
                    x.setInsCertNoEnc(crypto.encrypt(c.certNo()));
                    save(x);
                });
            }
            Settlement s = settlements.prepare(new SettlementService.PrepareForm(BIZ_TYPE, v.getPatientId(), id, "挂号费",
                    List.of(new SettlementService.ChargeLine("CHARGE", v.getChargeItemCode(), BigDecimal.ONE, v.getDeptId(), v.getDeptId(),
                            v.getDoctorId(), BIZ_TYPE, id, null)), ctx));
            tx.executeWithoutResult(st -> {
                Visit x = visit(id);
                x.setSettlementId(s.getId());
                if (x.getSettleType() == null) x.setSettleType(Settlement.SELF);
                save(x);
            });
            return new RegResult(view(id), settlements.view(s.getId()));
        } catch (RuntimeException e) {
            if (ctx != null) cancelInsRegister(ctx.psnNo(), ctx.mdtrtId(), v.getVisitNo());
            tx.executeWithoutResult(st -> RegisterSettlementListener.rollbackPaying(visits, schedules, visit(id)));
            throw e;
        }
    }

    /** 取消缴费（患者不挂了、改用其他方式）：作废待缴费单，号源按规则释放。 */
    public VisitVO cancelPayment(Long id) {
        Visit v = visit(id);
        if (!Visit.PAYING.equals(v.getStatus())) throw new BizException("opd.notPaying");
        if (v.getSettlementId() != null) settlements.cancel(v.getSettlementId(), null);
        else tx.executeWithoutResult(st -> RegisterSettlementListener.rollbackPaying(visits, schedules, visit(id)));
        return view(id);
    }

    /** 退号：全额退费、释放号源。只能退当天的号（参数控制），且医生尚未接诊。 */
    public RegResult cancelRegistration(Long id, String reason) {
        if (reason == null || reason.isBlank()) throw new BizException("opd.cancelReasonRequired");
        Visit v = visit(id);
        if (!NOT_SEEN.contains(v.getStatus())) throw new BizException("opd.notRegistered");
        if (params.getBool("opd.cancelSameDayOnly", true) && !v.getVisitDate().equals(LocalDate.now())) throw new BizException("opd.cancelSameDayOnly");
        SettlementService.SettlementVO refund = settlements.refund(v.getSettlementId(), reason.trim());
        return new RegResult(view(id), refund);
    }

    // ------------------------------------------------------------------ 爽约

    /** 预约时段结束超过设定分钟数仍未取号的，记为爽约并释放号源。 */
    public int markNoShows() {
        int minutes = params.getInt("opd.noShowMinutes", 30);
        LocalDateTime now = LocalDateTime.now();
        int n = 0;
        for (Visit v : visits.selectList(new LambdaQueryWrapper<Visit>().eq(Visit::getStatus, Visit.BOOKED)
                .le(Visit::getVisitDate, now.toLocalDate()).last("LIMIT 500"))) {
            if (!v.getVisitDate().atTime(v.getSlotEnd()).plusMinutes(minutes).isBefore(now)) continue;
            Boolean done = tx.execute(st -> {
                Visit x = visit(v.getId());
                if (!Visit.BOOKED.equals(x.getStatus())) return false;
                x.setStatus(Visit.NO_SHOW);
                save(x);
                schedules.release(x.getSlotId());
                return true;
            });
            if (Boolean.TRUE.equals(done)) n++;
        }
        return n;
    }

    // ------------------------------------------------------------------ 查询

    public record VisitQuery(LocalDate dateFrom, LocalDate dateTo, Long deptId, Long doctorId, String status, Long patientId,
                             String keyword, Long scheduleId) {}

    public PageResult<VisitVO> page(PageQuery q, VisitQuery f) {
        List<Long> patientIds = null;
        String kw = f.keyword() == null ? null : f.keyword().trim();
        boolean byNo = kw != null && kw.toUpperCase().startsWith("MZ");
        if (kw != null && !kw.isEmpty() && !byNo) {
            PageQuery pq = new PageQuery();
            pq.setSize(200);
            patientIds = patients.search(pq, kw).records().stream().map(PatientDtos.PatientVO::id).toList();
            if (patientIds.isEmpty()) return new PageResult<>(0, (int) q.getPage(), (int) q.getSize(), List.of());
        }
        var w = new LambdaQueryWrapper<Visit>()
                .ge(f.dateFrom() != null, Visit::getVisitDate, f.dateFrom()).le(f.dateTo() != null, Visit::getVisitDate, f.dateTo())
                .eq(f.deptId() != null, Visit::getDeptId, f.deptId()).eq(f.doctorId() != null, Visit::getDoctorId, f.doctorId())
                .eq(f.status() != null && !f.status().isBlank(), Visit::getStatus, f.status())
                .eq(f.patientId() != null, Visit::getPatientId, f.patientId())
                .eq(f.scheduleId() != null, Visit::getScheduleId, f.scheduleId())
                .eq(byNo, Visit::getVisitNo, byNo ? kw.toUpperCase() : null)
                .in(patientIds != null, Visit::getPatientId, patientIds)
                .orderByDesc(Visit::getVisitDate).orderByAsc(Visit::getSlotStart).orderByAsc(Visit::getQueueNo).orderByDesc(Visit::getCreatedAt);
        var page = visits.selectPage(q.toPage(), w);
        return PageResult.of(page, page.getRecords().stream().map(this::toVO).toList());
    }

    /** 某排班下需要通知的患者（停诊时用）。 */
    public List<VisitVO> activeOfSchedule(Long scheduleId) {
        return visits.selectList(new LambdaQueryWrapper<Visit>().eq(Visit::getScheduleId, scheduleId).in(Visit::getStatus, ACTIVE)
                .orderByAsc(Visit::getSlotStart)).stream().map(this::toVO).toList();
    }

    public VisitVO view(Long id) { return toVO(visit(id)); }

    public RegResult detail(Long id) {
        Visit v = visit(id);
        return new RegResult(toVO(v), v.getSettlementId() == null ? null : settlements.view(v.getSettlementId()));
    }

    // ------------------------------------------------------------------ 内部

    private Patient activePatient(Long id) {
        if (id == null) throw new BizException("error.validation", "patientId");
        Patient p = patients.get(id);
        if (p.getMergedIntoId() != null || !Integer.valueOf(1).equals(p.getStatus())) throw new BizException("opd.patientInactive");
        return p;
    }

    private Schedule openSchedule(Long id) {
        Schedule s = schedules.get(id);
        if (!Schedule.OPEN.equals(s.getStatus())) throw new BizException("opd.scheduleStopped");
        return s;
    }

    private void noDuplicate(Long patientId, Long scheduleId) {
        if (visits.exists(new LambdaQueryWrapper<Visit>().eq(Visit::getPatientId, patientId).eq(Visit::getScheduleId, scheduleId)
                .in(Visit::getStatus, ACTIVE))) throw new BizException("opd.duplicateVisit");
    }

    private Visit newVisit(Patient p, Schedule s, Slot slot, String status, String source) {
        Visit v = new Visit();
        v.setId(IdWorker.getId());
        v.setVisitNo(seq.next("VISIT_NO"));
        v.setPatientId(p.getId());
        v.setDeptId(s.getDeptId());
        v.setDoctorId(s.getDoctorId());
        v.setScheduleId(s.getId());
        v.setSlotId(slot.getId());
        v.setVisitDate(s.getWorkDate());
        v.setSlotStart(slot.getStartTime());
        v.setSlotEnd(slot.getEndTime());
        v.setClinicType(s.getClinicType());
        v.setChargeItemCode(s.getChargeItemCode());
        v.setStatus(status);
        v.setSource(source);
        v.setPriority(0);
        v.setCallCount(0);
        return v;
    }

    Visit visit(Long id) {
        Visit v = visits.selectById(id);
        if (v == null) throw BizException.notFound("visit");
        return v;
    }

    private void save(Visit v) {
        if (visits.updateById(v) != 1) throw new BizException("error.concurrentUpdate");
    }

    private void cancelInsRegister(String psnNo, String mdtrtId, String visitNo) {
        try {
            ins.cancelRegister(psnNo, mdtrtId, visitNo);
        } catch (ExtCallException e) {
            log.warn("撤销医保挂号失败 visitNo={}：{}", visitNo, e.getMessage());
        }
    }

    private VisitVO toVO(Visit v) {
        PatientDtos.PatientVO p = patients.toVO(patients.get(v.getPatientId()));
        Dept d = depts.get(v.getDeptId());
        Staff doc = v.getDoctorId() == null ? null : staff.get(v.getDoctorId());
        Settlement s = v.getSettlementId() == null ? null : settlements.get(v.getSettlementId());
        Schedule sc = schedules.get(v.getScheduleId());
        return new VisitVO(v.getId(), v.getVisitNo(), v.getPatientId(), p.patientNo(), p.name(), p.genderCode(), p.birthDate(), p.age(),
                d.getId(), d.getName(), d.getNameEn(), d.getLocation(), v.getDoctorId(), doc == null ? null : doc.getName(),
                doc == null ? null : doc.getNameEn(), v.getScheduleId(), v.getSlotId(), v.getVisitDate(), sc.getPeriod(), v.getSlotStart(),
                v.getSlotEnd(), v.getQueueNo(), v.getClinicType(), v.getStatus(), v.getSource(), Integer.valueOf(1).equals(v.getBooked()),
                v.getBookedAt(), v.getRegisteredAt(), v.getCancelledAt(), v.getCancelReason(), v.getSettleType(), v.getSettlementId(),
                s == null ? null : s.getStatus(), s == null ? null : s.getTotalAmount(), s == null ? null : s.getSelfPay(),
                v.getInsPsnNo(), v.getRemark(), v.getCreatedAt());
    }

    private static String trim(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > 200 ? t.substring(0, 200) : t;
    }
}

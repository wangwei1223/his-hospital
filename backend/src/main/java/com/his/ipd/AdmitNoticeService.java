package com.his.ipd;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.ipd.IpdEntities.AdmitNotice;
import com.his.opd.RegistrationService;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.patient.Patient;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 入院证：门诊 / 急诊医生在医生站开具，住院处按证登记入院。 */
@Service
public class AdmitNoticeService {
    static final Set<String> CONDITIONS = Set.of("GENERAL", "URGENT", "CRITICAL");

    private final IpdMappers.NoticeMapper notices;
    private final PatientService patients;
    private final DeptService depts;
    private final RegistrationService visits;
    private final SeqService seq;
    private final ParamService params;

    public AdmitNoticeService(IpdMappers.NoticeMapper notices, PatientService patients, DeptService depts, RegistrationService visits,
                              SeqService seq, ParamService params) {
        this.notices = notices; this.patients = patients; this.depts = depts; this.visits = visits; this.seq = seq; this.params = params;
    }

    public record NoticeForm(Long patientId, Long visitId, Long deptId, Long wardId, String diagCode, String diagName,
                             String admitCondition, BigDecimal suggestedDeposit, String remark) {}

    public record NoticeVO(Long id, String noticeNo, Long patientId, String patientNo, String patientName, String genderCode,
                           LocalDate birthDate, String age, Long visitId, String visitNo, Long deptId, String deptName, String deptNameEn,
                           Long wardId, String wardName, String wardNameEn, String diagCode, String diagName, String admitCondition,
                           BigDecimal suggestedDeposit, Long doctorId, String doctorName, LocalDateTime issuedAt, String status,
                           Long admissionId, String cancelReason, String remark) {}

    /** 开入院证。同一患者已有待入院的入院证时不能重复开（先作废旧证）。 */
    @Transactional
    public NoticeVO issue(NoticeForm f) {
        SessionUser u = CurrentUser.get();
        if (u.staffId() == null) throw new BizException("ipd.notDoctor");
        Patient p = activePatient(f.patientId());
        String visitNo = null;
        if (f.visitId() != null) {
            RegistrationService.VisitVO v = visits.view(f.visitId());
            if (!v.patientId().equals(p.getId())) throw new BizException("ipd.visitMismatch");
            visitNo = v.visitNo();
        }
        Dept dept = inpatientDept(f.deptId());
        Long wardId = f.wardId() == null ? null : wardOf(f.wardId()).getId();
        String diag = BedService.trim(f.diagName());
        if (diag == null) throw new BizException("ipd.diagRequired");
        String cond = f.admitCondition() == null ? "GENERAL" : f.admitCondition();
        if (!CONDITIONS.contains(cond)) throw new BizException("error.validation", "admitCondition");
        BigDecimal dep = f.suggestedDeposit() == null ? BigDecimal.valueOf(params.getInt("ipd.defaultDeposit", 3000)) : f.suggestedDeposit();
        if (dep.signum() < 0 || dep.scale() > 2 || dep.compareTo(BigDecimal.valueOf(1_000_000)) >= 0) throw new BizException("error.validation", "suggestedDeposit");
        if (notices.exists(new LambdaQueryWrapper<AdmitNotice>().eq(AdmitNotice::getPatientId, p.getId()).eq(AdmitNotice::getStatus, AdmitNotice.ISSUED)))
            throw new BizException("ipd.noticeExists");
        AdmitNotice n = new AdmitNotice();
        n.setNoticeNo(seq.next("ADMIT_NOTICE_NO"));
        n.setPatientId(p.getId());
        n.setVisitId(f.visitId());
        n.setDeptId(dept.getId());
        n.setWardId(wardId);
        n.setDiagCode(BedService.limit(BedService.trim(f.diagCode()), 32));
        n.setDiagName(BedService.limit(diag, 200));
        n.setAdmitCondition(cond);
        n.setSuggestedDeposit(dep);
        n.setDoctorId(u.staffId());
        n.setDoctorName(u.displayName());
        n.setIssuedAt(LocalDateTime.now());
        n.setStatus(AdmitNotice.ISSUED);
        n.setRemark(BedService.limit(BedService.trim(f.remark()), 200));
        notices.insert(n);
        return toVO(n, visitNo);
    }

    /** 作废入院证（未入院时）：开证医生本人或住院处。 */
    @Transactional
    public NoticeVO cancel(Long id, String reason) {
        AdmitNotice n = get(id);
        if (!AdmitNotice.ISSUED.equals(n.getStatus())) throw new BizException("ipd.noticeNotIssued");
        SessionUser u = CurrentUser.get();
        if (!Objects.equals(n.getDoctorId(), u.staffId()) && !u.has("ipd:admit")) throw new BizException("ipd.noticeNotMine");
        if (notices.transit(id, AdmitNotice.ISSUED, AdmitNotice.CANCELLED) != 1) throw new BizException("error.concurrentUpdate");
        n = get(id);
        n.setCancelReason(BedService.limit(BedService.trim(reason), 200));
        notices.updateById(n);
        return view(id);
    }

    public AdmitNotice get(Long id) {
        AdmitNotice n = notices.selectById(id);
        if (n == null) throw BizException.notFound("admitNotice");
        return n;
    }

    public NoticeVO view(Long id) {
        AdmitNotice n = get(id);
        return toVO(n, n.getVisitId() == null ? null : visits.view(n.getVisitId()).visitNo());
    }

    /** 待入院的入院证（住院处）：按开证时间倒序；keyword 匹配姓名、病历号、入院证号。 */
    public List<NoticeVO> pending(String keyword) {
        LambdaQueryWrapper<AdmitNotice> w = new LambdaQueryWrapper<AdmitNotice>().eq(AdmitNotice::getStatus, AdmitNotice.ISSUED)
                .orderByDesc(AdmitNotice::getIssuedAt).last("LIMIT 200");
        String k = BedService.trim(keyword);
        if (k != null) {
            List<Long> pids = patients.search(new com.his.common.api.PageQuery(), k).records().stream().map(x -> x.id()).toList();
            w.and(x -> {
                x.eq(AdmitNotice::getNoticeNo, k.toUpperCase());
                if (!pids.isEmpty()) x.or().in(AdmitNotice::getPatientId, pids);
            });
        }
        return toVOs(notices.selectList(w));
    }

    /** 某患者的入院证（医生站显示本次就诊已开的证）。 */
    public List<NoticeVO> ofPatient(Long patientId) {
        return toVOs(notices.selectList(new LambdaQueryWrapper<AdmitNotice>().eq(AdmitNotice::getPatientId, patientId)
                .orderByDesc(AdmitNotice::getIssuedAt).last("LIMIT 20")));
    }

    /** 入院登记占用入院证（并发时只有一个登记成功）。 */
    void markAdmitted(Long id, Long admissionId) {
        if (notices.transit(id, AdmitNotice.ISSUED, AdmitNotice.ADMITTED) != 1) throw new BizException("ipd.noticeNotIssued");
        AdmitNotice n = get(id);
        n.setAdmissionId(admissionId);
        notices.updateById(n);
    }

    /** 撤销入院：入院证恢复为待入院，可重新登记。 */
    void reopen(Long id) {
        if (id == null) return;
        if (notices.transit(id, AdmitNotice.ADMITTED, AdmitNotice.ISSUED) == 1) {
            AdmitNotice n = get(id);
            n.setAdmissionId(null);
            notices.updateById(n);
        }
    }

    // ------------------------------------------------------------------ 内部

    private List<NoticeVO> toVOs(List<AdmitNotice> rows) {
        Map<Long, String> visitNos = new HashMap<>();
        for (AdmitNotice n : rows) {
            if (n.getVisitId() != null && !visitNos.containsKey(n.getVisitId())) {
                try { visitNos.put(n.getVisitId(), visits.view(n.getVisitId()).visitNo()); } catch (BizException e) { visitNos.put(n.getVisitId(), null); }
            }
        }
        Map<Long, Patient> ps = patients.mapByIds(rows.stream().map(AdmitNotice::getPatientId).distinct().toList());
        return rows.stream().map(n -> toVO(n, visitNos.get(n.getVisitId()), ps.get(n.getPatientId()))).toList();
    }

    private NoticeVO toVO(AdmitNotice n, String visitNo) {
        return toVO(n, visitNo, patients.get(n.getPatientId()));
    }

    private NoticeVO toVO(AdmitNotice n, String visitNo, Patient p) {
        Dept d = depts.get(n.getDeptId());
        Dept w = n.getWardId() == null ? null : depts.get(n.getWardId());
        return new NoticeVO(n.getId(), n.getNoticeNo(), n.getPatientId(), p == null ? null : p.getPatientNo(), p == null ? null : p.getName(),
                p == null ? null : p.getGenderCode(), p == null ? null : p.getBirthDate(), p == null ? null : PatientService.age(p.getBirthDate()),
                n.getVisitId(), visitNo, d.getId(), d.getName(), d.getNameEn(), w == null ? null : w.getId(), w == null ? null : w.getName(),
                w == null ? null : w.getNameEn(), n.getDiagCode(), n.getDiagName(), n.getAdmitCondition(), n.getSuggestedDeposit(),
                n.getDoctorId(), n.getDoctorName(), n.getIssuedAt(), n.getStatus(), n.getAdmissionId(), n.getCancelReason(), n.getRemark());
    }

    Patient activePatient(Long id) {
        if (id == null) throw new BizException("error.validation", "patientId");
        Patient p = patients.get(id);
        if (p.getMergedIntoId() != null || !Integer.valueOf(1).equals(p.getStatus())) throw new BizException("ipd.patientInactive");
        return p;
    }

    /** 收治科室：在用、开展住院的科室（不能是病区本身）。 */
    Dept inpatientDept(Long deptId) {
        if (deptId == null) throw new BizException("error.validation", "deptId");
        Dept d = depts.get(deptId);
        if (!Integer.valueOf(1).equals(d.getStatus()) || !Integer.valueOf(1).equals(d.getInpatient()) || BedService.WARD.equals(d.getUnitType()))
            throw new BizException("ipd.deptNotInpatient", d.getName());
        return d;
    }

    Dept wardOf(Long wardId) {
        Dept w = depts.get(wardId);
        if (!BedService.WARD.equals(w.getUnitType()) || !Integer.valueOf(1).equals(w.getStatus())) throw new BizException("ipd.notWard", w.getName());
        return w;
    }
}

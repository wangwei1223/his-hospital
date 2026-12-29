package com.his.ipd;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.billing.InpatientAccountService;
import com.his.billing.Settlement;
import com.his.billing.SettlementService;
import com.his.catalog.CatalogServices;
import com.his.catalog.ClinicalItem;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.ext.insurance.InsuranceClient;
import com.his.ipd.IpdEntities.Admission;
import com.his.ipd.IpdEntities.AdmitNotice;
import com.his.ipd.IpdEntities.Bed;
import com.his.ipd.IpdEntities.BedStay;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.patient.Patient;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 入出转（IPD-01/02/12）：入院登记、押金、入科分床、转床、撤销入院。
 * <p>
 * 状态：REGISTERED 已登记待入科 → IN_WARD 在院（转科时 TRANSFERRING 转科中 → 转入病区接收后回到 IN_WARD）→ DISCHARGED 出院核对通过待结算
 * → SETTLED 已结算；未产生费用前可撤销（CANCELLED）。
 * 医保患者登记时办理 2401 入院，撤销时 2404。外部接口在数据库事务之外调用，失败时撤回已完成的步骤。
 */
@Slf4j
@Service
public class AdmissionService {
    public static final Set<String> ACTIVE = Set.of(Admission.REGISTERED, Admission.IN_WARD, Admission.TRANSFERRING, Admission.DISCHARGED);
    static final Set<String> SOURCES = Set.of("OUTPATIENT", "EMERGENCY", "TRANSFER", "OTHER");
    private static final Set<String> CERT_TYPES = Set.of("01", "02", "03");

    private final IpdMappers.AdmissionMapper admissions;
    private final IpdMappers.BedStayMapper stays;
    private final AdmitNoticeService notices;
    private final BedService beds;
    private final PatientService patients;
    private final DeptService depts;
    private final StaffService staff;
    private final InpatientAccountService accounts;
    private final SettlementService settlements;
    private final InsuranceClient ins;
    private final SeqService seq;
    private final SmCrypto crypto;
    private final ParamService params;
    private final TransactionTemplate tx;
    private final CatalogServices.ClinicalItemService clinicalItems;
    private final DailyBillingService daily;
    private final ObjectProvider<AdmissionHook> hooks;

    public AdmissionService(IpdMappers.AdmissionMapper admissions, IpdMappers.BedStayMapper stays, AdmitNoticeService notices, BedService beds,
                            PatientService patients, DeptService depts, StaffService staff, InpatientAccountService accounts,
                            SettlementService settlements, InsuranceClient ins, SeqService seq, SmCrypto crypto, ParamService params,
                            PlatformTransactionManager tm, CatalogServices.ClinicalItemService clinicalItems, DailyBillingService daily,
                            ObjectProvider<AdmissionHook> hooks) {
        this.clinicalItems = clinicalItems; this.daily = daily; this.hooks = hooks;
        this.admissions = admissions; this.stays = stays; this.notices = notices; this.beds = beds; this.patients = patients;
        this.depts = depts; this.staff = staff; this.accounts = accounts; this.settlements = settlements; this.ins = ins; this.seq = seq;
        this.crypto = crypto; this.params = params; this.tx = new TransactionTemplate(tm);
    }

    // ------------------------------------------------------------------ 数据结构

    public record InsForm(String certType, String certNo, String psnNo, String insutype) {}

    /** 入院登记。有入院证时科室、诊断、病情默认取入院证；无证登记须填原因。 */
    public record RegisterForm(Long noticeId, Long patientId, Long deptId, Long wardId, String admitSource, String admitCondition,
                               String diagCode, String diagName, String noNoticeReason, String settleType, InsForm ins, String remark) {}

    public record WardInForm(Long bedId, Long doctorId, Long nurseId) {}
    public record CareForm(Long doctorId, Long nurseId) {}
    public record BedForm(Long bedId) {}
    public record AmountForm(BigDecimal amount) {}
    public record ReasonForm(String reason) {}

    public record AdmissionVO(Long id, String admissionNo, Long patientId, String patientNo, String patientName, String genderCode,
                              LocalDate birthDate, String age, String allergyStatus, Long noticeId, String noNoticeReason,
                              Long deptId, String deptName, String deptNameEn, Long wardId, String wardName, String wardNameEn,
                              Long bedId, String bedNo, String roomNo, Long doctorId, String doctorName, String doctorNameEn,
                              Long nurseId, String nurseName, String nurseNameEn, String admitSource, String admitCondition,
                              String diagCode, String diagName, String status, LocalDateTime admittedAt, LocalDateTime wardInAt,
                              LocalDateTime dischargedAt, LocalDateTime settledAt, LocalDateTime cancelledAt, String cancelReason,
                              int days, String settleType, String insPsnNo, String insInsutype, BigDecimal deposit, BigDecimal charges,
                              BigDecimal balance, boolean lowBalance, String nursingLevel, String nursingLevelName,
                              String nursingLevelNameEn, String diet, String remark,
                              Long transferDeptId, String transferDeptName, String transferDeptNameEn, Long transferWardId,
                              String transferWardName, String transferWardNameEn, LocalDateTime transferOutAt,
                              LocalDateTime dischargePlanAt, String dischargeWay, String dischargeCheckedName, Long settlementId,
                              String illState) {}

    public record StayVO(Long id, Long deptId, String deptName, String deptNameEn, Long wardId, String wardName, String wardNameEn,
                         Long bedId, String bedNo, LocalDateTime startAt, LocalDateTime endAt, String reason) {}

    public record DetailVO(AdmissionVO admission, List<InpatientAccountService.DepositVO> deposits, List<StayVO> stays) {}

    /** 病区床位一览：床位 + 占床患者；待入科患者单独列出。 */
    public record BoardBed(BedService.BedVO bed, AdmissionVO patient) {}
    public record WardBoard(Long wardId, List<BoardBed> beds, List<AdmissionVO> waiting, BigDecimal warnAmount,
                            List<AdmissionVO> incoming, List<AdmissionVO> outgoing, List<AdmissionVO> discharged) {}

    /** 转出 / 出院前的核对结果。ok：没有必须处理的问题。 */
    public record CheckVO(AdmissionVO admission, List<AdmissionHook.Issue> issues, boolean ok) {}
    public record ReceiveForm(Long bedId, Long doctorId, Long nurseId) {}
    public record BackForm(Long bedId, String reason) {}

    public record Query(Long wardId, Long deptId, String status, String keyword, Boolean lowBalance, Boolean mine) {}

    // ------------------------------------------------------------------ 入院登记

    public AdmissionVO register(RegisterForm f) {
        Patient p = notices.activePatient(f.patientId());
        AdmitNotice n = null;
        if (f.noticeId() != null) {
            n = notices.get(f.noticeId());
            if (!AdmitNotice.ISSUED.equals(n.getStatus())) throw new BizException("ipd.noticeNotIssued");
            if (!n.getPatientId().equals(p.getId())) throw new BizException("ipd.noticePatientMismatch");
        }
        String noNotice = BedService.trim(f.noNoticeReason());
        if (n == null && noNotice == null) throw new BizException("ipd.noNoticeReasonRequired");
        if (admissions.exists(new LambdaQueryWrapper<Admission>().eq(Admission::getPatientId, p.getId()).in(Admission::getStatus, ACTIVE)))
            throw new BizException("ipd.alreadyAdmitted");
        Dept dept = notices.inpatientDept(f.deptId() != null ? f.deptId() : n == null ? null : n.getDeptId());
        Long wardId = f.wardId() != null ? f.wardId() : n != null && n.getWardId() != null ? n.getWardId() : defaultWard(dept.getId());
        Dept ward = notices.wardOf(wardId);
        String diag = BedService.trim(f.diagName());
        if (diag == null && n != null) diag = n.getDiagName();
        if (diag == null) throw new BizException("ipd.diagRequired");
        String diagCode = BedService.trim(f.diagName()) != null ? BedService.trim(f.diagCode()) : n == null ? null : n.getDiagCode();
        String cond = f.admitCondition() != null ? f.admitCondition() : n != null ? n.getAdmitCondition() : "GENERAL";
        if (!AdmitNoticeService.CONDITIONS.contains(cond)) throw new BizException("error.validation", "admitCondition");
        String source = f.admitSource() != null ? f.admitSource() : n != null ? "OUTPATIENT" : "OTHER";
        if (!SOURCES.contains(source)) throw new BizException("error.validation", "admitSource");
        InsInfo insInfo = insInfo(p, f.settleType(), f.ins());

        Admission a = new Admission();
        a.setId(IdWorker.getId());
        a.setAdmissionNo(seq.next("ADMISSION_NO"));
        a.setPatientId(p.getId());
        a.setNoticeId(n == null ? null : n.getId());
        a.setNoNoticeReason(n == null ? BedService.limit(noNotice, 200) : null);
        a.setDeptId(dept.getId());
        a.setWardId(ward.getId());
        a.setAdmitSource(source);
        a.setAdmitCondition(cond);
        a.setDiagCode(BedService.limit(diagCode, 32));
        a.setDiagName(BedService.limit(diag, 200));
        a.setStatus(Admission.REGISTERED);
        a.setAdmittedAt(LocalDateTime.now());
        a.setAdmittedBy(CurrentUser.idOrNull());
        a.setSettleType(insInfo == null ? Settlement.SELF : Settlement.INSURANCE);
        a.setRemark(BedService.limit(BedService.trim(f.remark()), 200));

        // 医保：先办理 2401 拿到住院就诊 ID，再落库；落库失败撤销 2401
        if (insInfo != null) {
            InsuranceClient.RegisterResult r = ins.admit(new InsuranceClient.IptAdmit(insInfo.psnNo(), insInfo.insutype(), insInfo.certType(),
                    insInfo.certNo(), a.getAdmissionNo(), p.getPatientNo(), null, null, dept.getCode(), dept.getName(), null,
                    a.getDiagCode(), a.getDiagName(), a.getAdmittedAt()));
            a.setInsPsnNo(insInfo.psnNo());
            a.setInsInsutype(insInfo.insutype());
            a.setInsMdtrtId(r.mdtrtId());
            a.setInsCertType(insInfo.certType());
            a.setInsCertNoEnc(crypto.encrypt(insInfo.certNo()));
        }
        AdmitNotice notice = n;
        try {
            tx.executeWithoutResult(st -> {
                admissions.insert(a);
                if (notice != null) notices.markAdmitted(notice.getId(), a.getId());
            });
        } catch (RuntimeException e) {
            if (a.getInsMdtrtId() != null) cancelInsQuietly(a);
            if (e.getMessage() != null && e.getMessage().contains("uk_ipd_admission_active")) throw new BizException("ipd.alreadyAdmitted");
            throw e;
        }
        return view(a.getId());
    }

    private record InsInfo(String certType, String certNo, String psnNo, String insutype) {}

    private InsInfo insInfo(Patient p, String settleType, InsForm f) {
        String type = settleType == null ? Settlement.SELF : settleType;
        if (Settlement.SELF.equals(type)) return null;
        if (!Settlement.INSURANCE.equals(type)) throw new BizException("error.validation", "settleType");
        if (f == null || BedService.trim(f.psnNo()) == null || BedService.trim(f.insutype()) == null) throw new BizException("ipd.insPersonRequired");
        String certType = f.certType() == null ? "02" : f.certType();
        if (!CERT_TYPES.contains(certType)) throw new BizException("error.validation", "certType");
        String no = BedService.trim(f.certNo());
        if (no == null && "02".equals(certType) && "01".equals(p.getIdTypeCode()) && p.getIdNoEnc() != null) no = crypto.decrypt(p.getIdNoEnc());
        if (no == null) throw new BizException("opd.certNoRequired");
        return new InsInfo(certType, no, f.psnNo().trim(), f.insutype().trim());
    }

    private void cancelInsQuietly(Admission a) {
        try { ins.cancelAdmit(a.getInsPsnNo(), a.getInsMdtrtId()); }
        catch (RuntimeException e) { log.error("撤销医保入院失败，请到医保端核对 admissionNo={} mdtrtId={}：{}", a.getAdmissionNo(), a.getInsMdtrtId(), e.getMessage()); }
    }

    /** 科室对应的病区（病区的上级科室为该科室）；没有或有多个时须手工选择。 */
    private Long defaultWard(Long deptId) {
        List<Dept> ws = depts.list(BedService.WARD, true).stream().filter(w -> deptId.equals(w.getParentId())).toList();
        if (ws.size() != 1) throw new BizException("ipd.wardRequired");
        return ws.getFirst().getId();
    }

    // ------------------------------------------------------------------ 押金

    /** 生成押金待缴单，随后用收费接口（现金 / 移动支付）收款。 */
    public SettlementService.SettlementVO collectDeposit(Long id, BigDecimal amount) {
        Admission a = get(id);
        if (!ACTIVE.contains(a.getStatus())) throw new BizException("ipd.notActive");
        if (amount == null || amount.compareTo(BigDecimal.valueOf(1_000_000)) >= 0) throw new BizException("error.validation", "amount");
        Settlement s = accounts.prepareDeposit(a.getPatientId(), id, amount);
        return settlements.view(s.getId());
    }

    /** 退还一张押金收据（全额原路退回）。在院期间退押金后余额不能为负。 */
    public SettlementService.SettlementVO refundDeposit(Long id, Long settlementId, String reason) {
        Admission a = get(id);
        Settlement s = accounts.depositReceipt(settlementId);
        if (!id.equals(s.getVisitId())) throw new BizException("ipd.depositMismatch");
        if (!Settlement.SETTLED.equals(s.getStatus())) throw new BizException("ipd.depositNotRefundable");
        // 出院结算时押金已冲抵（多退少补），结算后 / 结算中不能再单独退押金
        if (Admission.SETTLED.equals(a.getStatus()) || a.getSettlementId() != null) throw new BizException("ipd.depositSettled");
        String r = BedService.trim(reason);
        if (r == null) throw new BizException("ipd.reasonRequired");
        // 余额不足不能退；只有按日自动计费时不限（登记错误：先退押金再撤销入院，撤销时自动计费随之作废）
        if (!Admission.CANCELLED.equals(a.getStatus()) && accounts.account(id).balance().subtract(s.getSelfPay()).signum() < 0
                && accounts.hasChargesExceptDaily(id))
            throw new BizException("ipd.depositBalanceShort");
        return accounts.refundDeposit(settlementId, r);
    }

    /** 取消未付款的押金待缴单（收款对话框里患者放弃缴费）。 */
    public void cancelDeposit(Long id, Long settlementId) {
        get(id);
        Settlement s = accounts.depositReceipt(settlementId);
        if (!id.equals(s.getVisitId())) throw new BizException("ipd.depositMismatch");
        if (!Settlement.PENDING.equals(s.getStatus())) throw new BizException("ipd.depositNotPending");
        accounts.cancelSettlement(settlementId, "取消缴纳押金");
    }

    // ------------------------------------------------------------------ 入科 / 转床 / 医护

    /** 入科分床：病区护士为待入科患者分配床位、主管医生、责任护士。 */
    public AdmissionVO wardIn(Long id, WardInForm f) {
        Admission a0 = get(id);
        beds.checkWardScope(a0.getWardId());
        if (!Admission.REGISTERED.equals(a0.getStatus())) throw new BizException("ipd.notWaiting");
        if (f == null || f.bedId() == null) throw new BizException("ipd.bedRequired");
        Staff doc = f.doctorId() == null ? null : activeStaff(f.doctorId(), "DOCTOR");
        Staff nurse = f.nurseId() == null ? null : activeStaff(f.nurseId(), "NURSE");
        Patient p = patients.get(a0.getPatientId());
        LocalDateTime now = LocalDateTime.now();
        tx.executeWithoutResult(st -> {
            beds.occupy(f.bedId(), a0.getWardId(), id, p.getGenderCode());
            if (admissions.transit(id, Admission.REGISTERED, Admission.IN_WARD) != 1) throw new BizException("ipd.notWaiting");
            Admission a = get(id);
            a.setBedId(f.bedId());
            a.setWardInAt(now);
            if (doc != null) a.setDoctorId(doc.getId());
            if (nurse != null) a.setNurseId(nurse.getId());
            if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
            insertStay(a, f.bedId(), now, BedStay.WARD_IN);
        });
        daily.billAfterCommit(id);   // 入科当天的床位费、诊查费立即计（护理费等护理等级医嘱校对后计）
        return view(id);
    }

    /** 转床（同病区）。 */
    public AdmissionVO changeBed(Long id, Long bedId) {
        Admission a0 = get(id);
        beds.checkWardScope(a0.getWardId());
        if (!Admission.IN_WARD.equals(a0.getStatus())) throw new BizException("ipd.notInWard");
        if (bedId == null) throw new BizException("ipd.bedRequired");
        if (bedId.equals(a0.getBedId())) throw new BizException("ipd.sameBed");
        Patient p = patients.get(a0.getPatientId());
        LocalDateTime now = LocalDateTime.now();
        tx.executeWithoutResult(st -> {
            // 先释放原床再占新床（一个住院记录同时只占一张床）；占床失败整个事务回滚，原床保持占用
            beds.release(a0.getBedId(), id);
            beds.occupy(bedId, a0.getWardId(), id, p.getGenderCode());
            Admission a = get(id);
            closeStay(id, now);
            a.setBedId(bedId);
            if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
            insertStay(a, bedId, now, BedStay.CHANGE_BED);
        });
        return view(id);
    }

    /** 更换主管医生、责任护士。 */
    public AdmissionVO updateCare(Long id, CareForm f) {
        Admission a = get(id);
        beds.checkWardScope(a.getWardId());
        if (!Set.of(Admission.REGISTERED, Admission.IN_WARD).contains(a.getStatus())) throw new BizException("ipd.notActive");
        a.setDoctorId(f.doctorId() == null ? null : activeStaff(f.doctorId(), "DOCTOR").getId());
        a.setNurseId(f.nurseId() == null ? null : activeStaff(f.nurseId(), "NURSE").getId());
        if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
        return view(id);
    }

    private void insertStay(Admission a, Long bedId, LocalDateTime at, String reason) {
        BedStay s = new BedStay();
        s.setAdmissionId(a.getId());
        s.setDeptId(a.getDeptId());
        s.setWardId(a.getWardId());
        s.setBedId(bedId);
        s.setStartAt(at);
        s.setReason(reason);
        stays.insert(s);
    }

    private void closeStay(Long admissionId, LocalDateTime at) {
        for (BedStay s : stays.selectList(new LambdaQueryWrapper<BedStay>().eq(BedStay::getAdmissionId, admissionId).isNull(BedStay::getEndAt))) {
            s.setEndAt(at);
            stays.updateById(s);
        }
    }

    private Staff activeStaff(Long id, String type) {
        Staff s = staff.get(id);
        if (!Integer.valueOf(1).equals(s.getStatus()) || !type.equals(s.getStaffType())) throw new BizException("ipd.staffInvalid", s.getName());
        return s;
    }

    // ------------------------------------------------------------------ 撤销入院

    /**
     * 撤销入院（登记错误、患者不住了）：除按日自动计费外未产生其他费用、押金已全部退还时才可撤销（自动计费随之作废）。
     * 释放床位、撤销医保入院（2404），入院证恢复为待入院。
     */
    public AdmissionVO cancel(Long id, String reason) {
        Admission a = get(id);
        if (!Set.of(Admission.REGISTERED, Admission.IN_WARD).contains(a.getStatus())) throw new BizException("ipd.notCancellable");
        String r = BedService.trim(reason);
        if (r == null) throw new BizException("ipd.reasonRequired");
        if (accounts.hasChargesExceptDaily(id)) throw new BizException("ipd.hasCharges");
        for (Long sid : accounts.pendingDeposits(id)) accounts.cancelSettlement(sid, "撤销入院");
        if (accounts.account(id).deposit().signum() != 0) throw new BizException("ipd.depositNotRefunded");
        if (a.getInsMdtrtId() != null) ins.cancelAdmit(a.getInsPsnNo(), a.getInsMdtrtId());
        String from = a.getStatus();
        LocalDateTime now = LocalDateTime.now();
        tx.executeWithoutResult(st -> {
            if (admissions.transit(id, from, Admission.CANCELLED) != 1) throw new BizException("error.concurrentUpdate");
            Admission x = get(id);
            beds.release(x.getBedId(), id);
            closeStay(id, now);
            x.setCancelledAt(now);
            x.setCancelReason(BedService.limit(r, 200));
            admissions.updateById(x);
            daily.cancelAll(id, "撤销入院");   // 入科后自动计的床位费等随之作废
            notices.reopen(x.getNoticeId());
        });
        return view(id);
    }

    // ------------------------------------------------------------------ 转科（IPD-03）

    /** 护士校对转科医嘱后记录转科去向（医嘱模块调用，在其事务内）。 */
    public void setTransferPlan(Long id, Long orderId, Long deptId, Long wardId) {
        Admission a = get(id);
        if (!Admission.IN_WARD.equals(a.getStatus())) throw new BizException("ipd.notInWard");
        if (a.getDischargeOrderId() != null) throw new BizException("ipd.dischargePending");
        a.setTransferOrderId(orderId);
        a.setTransferDeptId(deptId);
        a.setTransferWardId(wardId);
        if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
    }

    /** 转科医嘱作废：清除未办理的转科去向。 */
    public void clearTransferPlan(Long id, Long orderId) {
        Admission a = get(id);
        if (!orderId.equals(a.getTransferOrderId()) || !Admission.IN_WARD.equals(a.getStatus())) return;
        a.setTransferOrderId(null);
        a.setTransferDeptId(null);
        a.setTransferWardId(null);
        if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
    }

    /** 办理转出前核对。 */
    public CheckVO transferCheck(Long id) {
        Admission a = get(id);
        beds.checkWardScope(a.getWardId());
        return new CheckVO(view(id), transferIssues(a), transferIssues(a).stream().noneMatch(i -> AdmissionHook.Issue.BLOCK.equals(i.level())));
    }

    private List<AdmissionHook.Issue> transferIssues(Admission a) {
        List<AdmissionHook.Issue> out = new ArrayList<>();
        if (a.getTransferOrderId() == null) out.add(AdmissionHook.Issue.block("NO_TRANSFER_ORDER", List.of()));
        LocalDateTime now = LocalDateTime.now();
        hooks.orderedStream().forEach(h -> out.addAll(h.transferIssues(a.getId(), now)));
        return out;
    }

    /** 办理转出：停止全部长期医嘱、释放床位，状态"转科中"，等待转入病区接收。 */
    public AdmissionVO transferOut(Long id) {
        Admission a0 = get(id);
        beds.checkWardScope(a0.getWardId());
        if (!Admission.IN_WARD.equals(a0.getStatus())) throw new BizException("ipd.notInWard");
        if (transferIssues(a0).stream().anyMatch(i -> AdmissionHook.Issue.BLOCK.equals(i.level()))) throw new BizException("ipd.checkFailed");
        LocalDateTime now = LocalDateTime.now();
        SessionUser u = CurrentUser.getOrNull();
        tx.executeWithoutResult(st -> {
            if (admissions.transit(id, Admission.IN_WARD, Admission.TRANSFERRING) != 1) throw new BizException("error.concurrentUpdate");
            hooks.orderedStream().forEach(h -> h.onTransferOut(id, a0.getTransferOrderId(), now));
            Admission a = get(id);   // 医嘱停止后再读（版本号）
            a.setNursingLevel(null);
            a.setIllState(null);
            a.setDiet(null);
            beds.release(a.getBedId(), id);
            closeStay(id, now);
            a.setTransferFromWardId(a.getWardId());
            a.setTransferFromDeptId(a.getDeptId());
            a.setTransferFromBedId(a.getBedId());
            a.setTransferOutAt(now);
            a.setBedId(null);
            if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
            log.info("转出 admissionNo={} by={}", a.getAdmissionNo(), u == null ? null : u.username());
        });
        return view(id);
    }

    /** 转入病区接收：分床、主管医生、责任护士，科室 / 病区改为转入科室。 */
    public AdmissionVO receiveTransfer(Long id, ReceiveForm f) {
        Admission a0 = get(id);
        if (!Admission.TRANSFERRING.equals(a0.getStatus())) throw new BizException("ipd.notTransferring");
        beds.checkWardScope(a0.getTransferWardId());
        if (f == null || f.bedId() == null) throw new BizException("ipd.bedRequired");
        Staff doc = f.doctorId() == null ? null : activeStaff(f.doctorId(), "DOCTOR");
        Staff nurse = f.nurseId() == null ? null : activeStaff(f.nurseId(), "NURSE");
        Patient p = patients.get(a0.getPatientId());
        LocalDateTime now = LocalDateTime.now();
        tx.executeWithoutResult(st -> {
            beds.occupy(f.bedId(), a0.getTransferWardId(), id, p.getGenderCode());
            if (admissions.transit(id, Admission.TRANSFERRING, Admission.IN_WARD) != 1) throw new BizException("error.concurrentUpdate");
            Admission a = get(id);
            a.setDeptId(a.getTransferDeptId());
            a.setWardId(a.getTransferWardId());
            a.setBedId(f.bedId());
            a.setDoctorId(doc == null ? null : doc.getId());
            a.setNurseId(nurse == null ? null : nurse.getId());
            clearTransfer(a);
            a.setNursingLevel(null);
            a.setIllState(null);
            a.setDiet(null);
            if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
            insertStay(a, f.bedId(), now, BedStay.TRANSFER);
        });
        daily.billAfterCommit(id);
        return view(id);
    }

    /** 撤销转科（转科中、未接收）：回到原病区，默认回原床位；已停止的医嘱不恢复，由医生重开。 */
    public AdmissionVO cancelTransfer(Long id, Long bedId) {
        Admission a0 = get(id);
        if (!Admission.TRANSFERRING.equals(a0.getStatus())) throw new BizException("ipd.notTransferring");
        beds.checkWardScope(a0.getTransferFromWardId());
        Long bed = bedId != null ? bedId : a0.getTransferFromBedId();
        if (bed == null) throw new BizException("ipd.bedRequired");
        Patient p = patients.get(a0.getPatientId());
        LocalDateTime now = LocalDateTime.now();
        tx.executeWithoutResult(st -> {
            beds.occupy(bed, a0.getTransferFromWardId(), id, p.getGenderCode());
            if (admissions.transit(id, Admission.TRANSFERRING, Admission.IN_WARD) != 1) throw new BizException("error.concurrentUpdate");
            Admission a = get(id);
            a.setBedId(bed);
            clearTransfer(a);
            if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
            insertStay(a, bed, now, BedStay.RETURN);
        });
        daily.billAfterCommit(id);
        return view(id);
    }

    private static void clearTransfer(Admission a) {
        a.setTransferOrderId(null);
        a.setTransferDeptId(null);
        a.setTransferWardId(null);
        a.setTransferOutAt(null);
        a.setTransferFromWardId(null);
        a.setTransferFromDeptId(null);
        a.setTransferFromBedId(null);
    }

    // ------------------------------------------------------------------ 出院核对（IPD-13）

    /** 护士校对出院医嘱后记录计划出院（"待出院"）。 */
    public void setDischargePlan(Long id, Long orderId, LocalDateTime planAt, String way) {
        Admission a = get(id);
        if (!Admission.IN_WARD.equals(a.getStatus())) throw new BizException("ipd.notInWard");
        if (a.getTransferOrderId() != null) throw new BizException("ipd.transferPending");
        a.setDischargeOrderId(orderId);
        a.setDischargePlanAt(planAt);
        a.setDischargeWay(way);
        if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
    }

    public void clearDischargePlan(Long id, Long orderId) {
        Admission a = get(id);
        if (!orderId.equals(a.getDischargeOrderId()) || !Admission.IN_WARD.equals(a.getStatus())) return;
        a.setDischargeOrderId(null);
        a.setDischargePlanAt(null);
        a.setDischargeWay(null);
        if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
    }

    public CheckVO dischargeCheck(Long id) {
        Admission a = get(id);
        beds.checkWardScope(a.getWardId());
        List<AdmissionHook.Issue> issues = dischargeIssues(a);
        return new CheckVO(view(id), issues, issues.stream().noneMatch(i -> AdmissionHook.Issue.BLOCK.equals(i.level())));
    }

    private List<AdmissionHook.Issue> dischargeIssues(Admission a) {
        List<AdmissionHook.Issue> out = new ArrayList<>();
        if (a.getDischargeOrderId() == null) out.add(AdmissionHook.Issue.block("NO_DISCHARGE_ORDER", List.of()));
        LocalDateTime now = LocalDateTime.now();
        hooks.orderedStream().forEach(h -> out.addAll(h.dischargeIssues(a.getId(), now)));
        BigDecimal bal = accounts.account(a.getId()).balance();
        if (bal.signum() < 0) out.add(AdmissionHook.Issue.warn("ARREARS", List.of(bal.negate().toPlainString())));
        return out;
    }

    /**
     * 出院核对通过：停止全部医嘱、释放床位、状态"已出院待结算"，冲销出院当天及以后的自动计费（当天入出院保留 1 天）。
     * 医保患者先办理出院（2402），本地失败时撤销（2405）。
     */
    public AdmissionVO discharge(Long id) {
        Admission a0 = get(id);
        beds.checkWardScope(a0.getWardId());
        if (!Admission.IN_WARD.equals(a0.getStatus())) throw new BizException("ipd.notInWard");
        if (dischargeIssues(a0).stream().anyMatch(i -> AdmissionHook.Issue.BLOCK.equals(i.level()))) throw new BizException("ipd.checkFailed");
        LocalDateTime now = LocalDateTime.now();
        Dept dept = depts.get(a0.getDeptId());
        if (a0.getInsMdtrtId() != null)
            ins.discharge(a0.getInsPsnNo(), a0.getInsMdtrtId(), a0.getInsInsutype(), now, a0.getDiagCode(), a0.getDiagName(), dept.getCode(), dept.getName(),
                    a0.getDischargeWay());
        SessionUser u = CurrentUser.getOrNull();
        try {
            tx.executeWithoutResult(st -> {
                if (admissions.transit(id, Admission.IN_WARD, Admission.DISCHARGED) != 1) throw new BizException("error.concurrentUpdate");
                hooks.orderedStream().forEach(h -> h.onDischarge(id, a0.getDischargeOrderId(), now));
                Admission a = get(id);
                a.setNursingLevel(null);
                a.setIllState(null);
                a.setDiet(null);
                beds.release(a.getBedId(), id);
                closeStay(id, now);
                a.setDischargeBedId(a.getBedId());
                a.setBedId(null);
                a.setDischargedAt(now);
                a.setDischargeCheckedBy(u == null ? null : u.userId());
                a.setDischargeCheckedName(u == null ? null : u.displayName());
                if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
                daily.reverseFrom(id, now.toLocalDate(), true, DISCHARGE_REASON);
            });
        } catch (RuntimeException e) {
            if (a0.getInsMdtrtId() != null) {
                try { ins.cancelDischarge(a0.getInsPsnNo(), a0.getInsMdtrtId()); }
                catch (RuntimeException x) { log.error("撤销医保出院失败，请到医保端核对 admissionNo={}：{}", a0.getAdmissionNo(), x.getMessage()); }
            }
            throw e;
        }
        return view(id);
    }

    static final String DISCHARGE_REASON = "出院";

    /** 撤销出院（未结算）：回到在院，默认回原床位；出院时冲销的自动计费恢复补计；医保撤销出院（2405）。 */
    public AdmissionVO cancelDischarge(Long id, Long bedId, String reason) {
        Admission a0 = get(id);
        beds.checkWardScope(a0.getWardId());
        if (!Admission.DISCHARGED.equals(a0.getStatus())) throw new BizException("ipd.notDischarged");
        if (BedService.trim(reason) == null) throw new BizException("ipd.reasonRequired");
        if (a0.getSettlementId() != null) throw new BizException("ipd.settlePending");   // 待缴费的结算单先作废
        Long bed = bedId != null ? bedId : a0.getDischargeBedId();
        if (bed == null) throw new BizException("ipd.bedRequired");
        Patient p = patients.get(a0.getPatientId());
        if (a0.getInsMdtrtId() != null) ins.cancelDischarge(a0.getInsPsnNo(), a0.getInsMdtrtId());
        LocalDateTime now = LocalDateTime.now();
        tx.executeWithoutResult(st -> {
            beds.occupy(bed, a0.getWardId(), id, p.getGenderCode());
            if (admissions.transit(id, Admission.DISCHARGED, Admission.IN_WARD) != 1) throw new BizException("error.concurrentUpdate");
            Admission a = get(id);
            daily.restoreFrom(id, a.getDischargedAt().toLocalDate(), DISCHARGE_REASON);
            a.setBedId(bed);
            a.setDischargedAt(null);
            a.setDischargeOrderId(null);
            a.setDischargePlanAt(null);
            a.setDischargeWay(null);
            a.setDischargeBedId(null);
            a.setDischargeCheckedBy(null);
            a.setDischargeCheckedName(null);
            a.setSettlementId(null);
            a.setRemark(BedService.limit(BedService.trim(reason), 200));
            if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
            insertStay(a, bed, now, BedStay.RETURN);
        });
        daily.billAfterCommit(id);
        return view(id);
    }

    /** 某状态下患者的住院上下文（结算用）：医保信息解密后只在内存中使用。 */
    public SettlementService.InsContext insContext(Long id) {
        Admission a = get(id);
        if (a.getInsMdtrtId() == null) return null;
        return new SettlementService.InsContext(a.getInsPsnNo(), a.getInsInsutype(), a.getInsMdtrtId(), a.getInsCertType(),
                a.getInsCertNoEnc() == null ? null : crypto.decrypt(a.getInsCertNoEnc()));
    }

    /** 记录出院结算单（待缴费单生成后）。 */
    public void setSettlement(Long id, Long settlementId) {
        Admission a = get(id);
        a.setSettlementId(settlementId);
        if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
    }

    // ------------------------------------------------------------------ 查询

    // ------------------------------------------------------------------ 供医嘱等临床模块使用

    /** 开医嘱 / 校对时的住院上下文。 */
    public record OrderContext(Long id, String admissionNo, Long patientId, Long deptId, Long wardId, String status) {
        public boolean inWard() { return Admission.IN_WARD.equals(status); }
    }

    /** 取住院上下文并校验数据范围（医生、护士只能操作自己科室 / 病区的患者；无数据范围限制的不校验）。 */
    public OrderContext orderContext(Long id) {
        Admission a = get(id);
        checkScope(a.getWardId(), a.getDeptId());
        return new OrderContext(a.getId(), a.getAdmissionNo(), a.getPatientId(), a.getDeptId(), a.getWardId(), a.getStatus());
    }

    /** 按住院号（腕带二维码）取住院上下文并校验数据范围；找不到返回 null。 */
    public OrderContext orderContextByNo(String admissionNo) {
        if (admissionNo == null || admissionNo.isBlank()) return null;
        Admission a = admissions.selectOne(new LambdaQueryWrapper<Admission>().eq(Admission::getAdmissionNo, admissionNo.trim()).last("LIMIT 1"));
        if (a == null) return null;
        checkScope(a.getWardId(), a.getDeptId());
        return new OrderContext(a.getId(), a.getAdmissionNo(), a.getPatientId(), a.getDeptId(), a.getWardId(), a.getStatus());
    }

    /** 校验病区存在且在当前用户数据范围内。 */
    public void checkWardAccess(Long wardId) {
        beds.ward(wardId);
        beds.checkWardScope(wardId);
    }

    private static void checkScope(Long wardId, Long deptId) {
        SessionUser u = CurrentUser.getOrNull();
        if (u == null || u.scopeDeptIds() == null || u.scopeDeptIds().isEmpty()) return;
        if (!u.scopeDeptIds().contains(wardId) && !u.scopeDeptIds().contains(deptId))
            throw new BizException(org.springframework.http.HttpStatus.FORBIDDEN, "ipd.wardOutOfScope");
    }

    /** 护士校对护理等级 / 饮食 / 病情医嘱后更新床位卡显示（null 表示当前没有有效医嘱）。 */
    @Transactional
    public void setCareFlags(Long id, String nursingLevel, String diet, String illState) {
        Admission a = get(id);
        a.setNursingLevel(nursingLevel);
        a.setDiet(diet);
        a.setIllState(illState);
        if (admissions.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
    }

    public List<AdmissionVO> views(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return toVOs(admissions.selectByIds(ids));
    }

    public Admission get(Long id) {
        Admission a = admissions.selectById(id);
        if (a == null) throw BizException.notFound("admission");
        return a;
    }

    public AdmissionVO view(Long id) { return toVOs(List.of(get(id))).getFirst(); }

    public DetailVO detail(Long id) {
        AdmissionVO a = view(id);
        List<BedStay> rows = stays.selectList(new LambdaQueryWrapper<BedStay>().eq(BedStay::getAdmissionId, id).orderByAsc(BedStay::getStartAt));
        Map<Long, Bed> bs = beds.mapByIds(rows.stream().map(BedStay::getBedId).distinct().toList());
        Map<Long, Dept> ds = new HashMap<>();
        List<StayVO> sv = rows.stream().map(s -> {
            Dept d = ds.computeIfAbsent(s.getDeptId(), depts::get), w = ds.computeIfAbsent(s.getWardId(), depts::get);
            Bed b = bs.get(s.getBedId());
            return new StayVO(s.getId(), d.getId(), d.getName(), d.getNameEn(), w.getId(), w.getName(), w.getNameEn(), s.getBedId(),
                    b == null ? null : b.getBedNo(), s.getStartAt(), s.getEndAt(), s.getReason());
        }).toList();
        return new DetailVO(a, accounts.deposits(id), sv);
    }

    /** 多个住院的床位经历（按开始时间），不校验数据范围（供病历时限计算）。 */
    public Map<Long, List<StayVO>> stays(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        List<BedStay> rows = stays.selectList(new LambdaQueryWrapper<BedStay>().in(BedStay::getAdmissionId, ids).orderByAsc(BedStay::getStartAt));
        Map<Long, Dept> ds = new HashMap<>();
        Map<Long, List<StayVO>> out = new HashMap<>();
        for (BedStay s : rows) {
            Dept d = ds.computeIfAbsent(s.getDeptId(), depts::get), w = ds.computeIfAbsent(s.getWardId(), depts::get);
            out.computeIfAbsent(s.getAdmissionId(), k -> new ArrayList<>()).add(new StayVO(s.getId(), d.getId(), d.getName(), d.getNameEn(),
                    w.getId(), w.getName(), w.getNameEn(), s.getBedId(), null, s.getStartAt(), s.getEndAt(), s.getReason()));
        }
        return out;
    }

    /** 患者当前未结束的住院记录（没有返回 null）。 */
    public AdmissionVO activeOf(Long patientId) {
        Admission a = admissions.selectOne(new LambdaQueryWrapper<Admission>().eq(Admission::getPatientId, patientId)
                .in(Admission::getStatus, ACTIVE).last("LIMIT 1"));
        return a == null ? null : view(a.getId());
    }

    public PageResult<AdmissionVO> page(PageQuery q, Query f) {
        LambdaQueryWrapper<Admission> w = where(f);
        if (Boolean.TRUE.equals(f.lowBalance())) {
            // 余额要汇总押金与费用，先取全部符合条件的记录再过滤分页（在院患者不超过床位数）
            List<AdmissionVO> all = toVOs(admissions.selectList(w)).stream().filter(AdmissionVO::lowBalance).toList();
            long pg = Math.max(q.getPage(), 1), size = Math.min(Math.max(q.getSize(), 1), 200);
            int from = (int) Math.min((pg - 1) * size, all.size());
            int to = (int) Math.min(from + size, all.size());
            return new PageResult<>(all.size(), (int) pg, (int) size, all.subList(from, to));
        }
        var page = admissions.selectPage(q.toPage(), w);
        return PageResult.of(page, toVOs(page.getRecords()));
    }

    /**
     * 运行病历范围（书写时限、环节质控）：在科、转科中、已出院未结算，以及 settledDays 天内出院已结算的；不含待入科、已撤销。
     * mine = 我主管的患者；数据范围同 page（病区护士、住院医生按科室，病案质控看全院）。
     */
    public List<AdmissionVO> running(Long deptId, String keyword, boolean mine, int settledDays) {
        LambdaQueryWrapper<Admission> w = where(new Query(null, deptId, "ALL", keyword, null, mine));
        LocalDateTime since = LocalDate.now().minusDays(settledDays).atStartOfDay();
        w.and(x -> x.in(Admission::getStatus, Admission.IN_WARD, Admission.TRANSFERRING, Admission.DISCHARGED)
                .or(y -> y.eq(Admission::getStatus, Admission.SETTLED).ge(Admission::getDischargedAt, since)));
        return toVOs(admissions.selectList(w.last("LIMIT 500")));
    }

    /** 某段时间出院的住院记录（病案首页编码工作单），按出院时间倒序，最多 500 条。 */
    public List<AdmissionVO> discharged(LocalDate from, LocalDate to, Long deptId, String keyword) {
        LambdaQueryWrapper<Admission> w = where(new Query(null, deptId, "ALL", keyword, null, false));
        w.in(Admission::getStatus, Admission.DISCHARGED, Admission.SETTLED)
                .ge(from != null, Admission::getDischargedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, Admission::getDischargedAt, to == null ? null : to.plusDays(1).atStartOfDay());
        List<AdmissionVO> out = new ArrayList<>(toVOs(admissions.selectList(w.last("LIMIT 500"))));
        out.sort(Comparator.comparing(AdmissionVO::dischargedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    /** 按住院号 / 姓名 / 病案号找住院 ID（含已出院；最多 2000 条）。归档病案检索用。 */
    public Set<Long> idsByKeyword(String keyword) {
        LambdaQueryWrapper<Admission> w = where(new Query(null, null, "ALL", keyword, null, false));
        w.select(Admission::getId);
        Set<Long> out = new HashSet<>();
        admissions.selectList(w.last("LIMIT 2000")).forEach(x -> out.add(x.getId()));
        return out;
    }

    /** 某段时间各科室出院人数（终末质控统计）。 */
    public Map<Long, Integer> dischargedCountByDept(LocalDate from, LocalDate to) {
        Map<Long, Integer> out = new HashMap<>();
        admissions.selectMaps(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Admission>()
                        .select("dept_id", "count(*) AS cnt").in("status", Admission.DISCHARGED, Admission.SETTLED)
                        .ge("discharged_at", from.atStartOfDay()).lt("discharged_at", to.plusDays(1).atStartOfDay()).groupBy("dept_id"))
                .forEach(m -> {
                    Object d = m.get("dept_id"), c = m.get("cnt");
                    if (d instanceof Number dn && c instanceof Number cn) out.put(dn.longValue(), cn.intValue());
                });
        return out;
    }

    /** 第几次住院：该患者入院时间不晚于本次的有效住院记录数。 */
    public int admitTimes(Long admissionId) {
        Admission a = get(admissionId);
        return Math.toIntExact(admissions.selectCount(new LambdaQueryWrapper<Admission>().eq(Admission::getPatientId, a.getPatientId())
                .ne(Admission::getStatus, Admission.CANCELLED).le(Admission::getAdmittedAt, a.getAdmittedAt())));
    }

    private LambdaQueryWrapper<Admission> where(Query f) {
        LambdaQueryWrapper<Admission> w = new LambdaQueryWrapper<Admission>()
                .eq(f.wardId() != null, Admission::getWardId, f.wardId())
                .eq(f.deptId() != null, Admission::getDeptId, f.deptId())
                .orderByDesc(Admission::getAdmittedAt);
        if (Boolean.TRUE.equals(f.mine())) {
            Long sid = CurrentUser.get().staffId();
            w.eq(Admission::getDoctorId, sid == null ? -1L : sid);
        }
        String st = BedService.trim(f.status());
        if (st == null || "ACTIVE".equals(st)) w.in(Admission::getStatus, ACTIVE);
        else if (!"ALL".equals(st)) w.eq(Admission::getStatus, st);
        String k = BedService.trim(f.keyword());
        if (k != null) {
            List<Long> pids = patients.search(new PageQuery(), k).records().stream().map(x -> x.id()).toList();
            w.and(x -> {
                x.eq(Admission::getAdmissionNo, k.toUpperCase());
                if (!pids.isEmpty()) x.or().in(Admission::getPatientId, pids);
            });
        }
        // 病区护士、住院医生只看自己数据范围内的病区 / 科室；住院处、财务、院领导看全院
        SessionUser u = CurrentUser.getOrNull();
        if (u != null && u.has("ipd:ward") && !u.has("ipd:admit") && u.scopeDeptIds() != null && !u.scopeDeptIds().isEmpty()) {
            Set<Long> scope = u.scopeDeptIds();
            w.and(x -> x.in(Admission::getWardId, scope).or().in(Admission::getDeptId, scope));
        }
        return w;
    }

    /** 病区床位一览。 */
    public WardBoard board(Long wardId) {
        beds.ward(wardId);
        beds.checkWardScope(wardId);
        List<BedService.BedVO> bedList = beds.list(wardId);
        List<Admission> rows = admissions.selectList(new LambdaQueryWrapper<Admission>().eq(Admission::getWardId, wardId)
                .in(Admission::getStatus, Admission.REGISTERED, Admission.IN_WARD).orderByAsc(Admission::getAdmittedAt));
        Map<Long, AdmissionVO> byId = new HashMap<>();
        List<AdmissionVO> vos = toVOs(rows);
        vos.forEach(v -> byId.put(v.id(), v));
        List<BoardBed> out = bedList.stream().map(b -> new BoardBed(b, b.admissionId() == null ? null : byId.get(b.admissionId()))).toList();
        List<AdmissionVO> waiting = vos.stream().filter(v -> Admission.REGISTERED.equals(v.status())).toList();
        // 待转入：转科中、转入本病区；今天出院核对的（可撤销出院）
        List<AdmissionVO> incoming = toVOs(admissions.selectList(new LambdaQueryWrapper<Admission>().eq(Admission::getTransferWardId, wardId)
                .eq(Admission::getStatus, Admission.TRANSFERRING).orderByAsc(Admission::getTransferOutAt)));
        // 本病区已转出、对方未接收（可撤销转科）
        List<AdmissionVO> outgoing = toVOs(admissions.selectList(new LambdaQueryWrapper<Admission>().eq(Admission::getTransferFromWardId, wardId)
                .eq(Admission::getStatus, Admission.TRANSFERRING).orderByAsc(Admission::getTransferOutAt)));
        List<AdmissionVO> discharged = toVOs(admissions.selectList(new LambdaQueryWrapper<Admission>().eq(Admission::getWardId, wardId)
                .eq(Admission::getStatus, Admission.DISCHARGED).ge(Admission::getDischargedAt, LocalDate.now().minusDays(2).atStartOfDay())
                .orderByDesc(Admission::getDischargedAt)));
        return new WardBoard(wardId, out, waiting, warnAmount(), incoming, outgoing, discharged);
    }

    /** 病区在科患者（按床号），护理批量录入用。 */
    public List<AdmissionVO> inWard(Long wardId) {
        checkWardAccess(wardId);
        List<AdmissionVO> vos = new ArrayList<>(toVOs(admissions.selectList(new LambdaQueryWrapper<Admission>().eq(Admission::getWardId, wardId)
                .eq(Admission::getStatus, Admission.IN_WARD))));
        vos.sort(Comparator.comparing((AdmissionVO v) -> v.bedNo() == null ? "~" : String.format("%6s", v.bedNo())));
        return vos;
    }

    private BigDecimal warnAmount() { return BigDecimal.valueOf(params.getInt("ipd.depositWarnAmount", 1000)); }

    /** 在院天数（算入不算出）：在院时 = 入院日到今天（含今天）；已出院 = 入院日到出院日（不含出院日），至少 1 天。 */
    static int days(LocalDateTime admittedAt, LocalDateTime endAt) {
        LocalDate from = admittedAt.toLocalDate();
        if (endAt == null) return (int) ChronoUnit.DAYS.between(from, LocalDate.now()) + 1;
        return (int) Math.max(1, ChronoUnit.DAYS.between(from, endAt.toLocalDate()));
    }

    private static String lv(Map<String, ClinicalItem> m, Admission a, boolean zh) {
        ClinicalItem c = a.getNursingLevel() == null ? null : m.get(a.getNursingLevel());
        return c == null ? null : zh ? c.getName() : c.getNameEn();
    }

    private List<AdmissionVO> toVOs(List<Admission> rows) {
        if (rows.isEmpty()) return List.of();
        Map<Long, Patient> ps = patients.mapByIds(rows.stream().map(Admission::getPatientId).distinct().toList());
        Map<Long, Bed> bs = beds.mapByIds(rows.stream().map(Admission::getBedId).filter(Objects::nonNull).distinct().toList());
        Map<Long, InpatientAccountService.Account> acc = accounts.accounts(rows.stream().map(Admission::getId).toList());
        Map<String, ClinicalItem> levels = clinicalItems.mapByCodes(rows.stream().map(Admission::getNursingLevel).filter(Objects::nonNull).distinct().toList());
        Map<Long, Dept> ds = new HashMap<>();
        Map<Long, Staff> ss = new HashMap<>();
        BigDecimal warn = warnAmount();
        List<AdmissionVO> out = new ArrayList<>();
        for (Admission a : rows) {
            Patient p = ps.get(a.getPatientId());
            Dept d = ds.computeIfAbsent(a.getDeptId(), depts::get), w = ds.computeIfAbsent(a.getWardId(), depts::get);
            Bed b = a.getBedId() == null ? null : bs.get(a.getBedId());
            Dept td = a.getTransferDeptId() == null ? null : ds.computeIfAbsent(a.getTransferDeptId(), depts::get);
            Dept tw = a.getTransferWardId() == null ? null : ds.computeIfAbsent(a.getTransferWardId(), depts::get);
            Staff doc = a.getDoctorId() == null ? null : ss.computeIfAbsent(a.getDoctorId(), staff::get);
            Staff nurse = a.getNurseId() == null ? null : ss.computeIfAbsent(a.getNurseId(), staff::get);
            InpatientAccountService.Account ac = acc.get(a.getId());
            LocalDateTime end = a.getDischargedAt() != null ? a.getDischargedAt() : a.getCancelledAt();
            boolean active = ACTIVE.contains(a.getStatus());
            out.add(new AdmissionVO(a.getId(), a.getAdmissionNo(), a.getPatientId(), p == null ? null : p.getPatientNo(),
                    p == null ? null : p.getName(), p == null ? null : p.getGenderCode(), p == null ? null : p.getBirthDate(),
                    p == null ? null : PatientService.age(p.getBirthDate()), p == null ? null : p.getAllergyStatus(), a.getNoticeId(),
                    a.getNoNoticeReason(), d.getId(), d.getName(), d.getNameEn(), w.getId(), w.getName(), w.getNameEn(), a.getBedId(),
                    b == null ? null : b.getBedNo(), b == null ? null : b.getRoomNo(), a.getDoctorId(), doc == null ? null : doc.getName(),
                    doc == null ? null : doc.getNameEn(), a.getNurseId(), nurse == null ? null : nurse.getName(),
                    nurse == null ? null : nurse.getNameEn(), a.getAdmitSource(), a.getAdmitCondition(), a.getDiagCode(), a.getDiagName(),
                    a.getStatus(), a.getAdmittedAt(), a.getWardInAt(), a.getDischargedAt(), a.getSettledAt(), a.getCancelledAt(),
                    a.getCancelReason(), days(a.getAdmittedAt(), end), a.getSettleType(), a.getInsPsnNo(), a.getInsInsutype(),
                    ac.deposit(), ac.charges(), ac.balance(), active && ac.balance().compareTo(warn) < 0, a.getNursingLevel(),
                    lv(levels, a, true), lv(levels, a, false), a.getDiet(), a.getRemark(),
                    a.getTransferDeptId(), td == null ? null : td.getName(), td == null ? null : td.getNameEn(), a.getTransferWardId(),
                    tw == null ? null : tw.getName(), tw == null ? null : tw.getNameEn(), a.getTransferOutAt(),
                    a.getDischargePlanAt(), a.getDischargeWay(), a.getDischargeCheckedName(), a.getSettlementId(),
                    a.getIllState()));
        }
        return out;
    }
}

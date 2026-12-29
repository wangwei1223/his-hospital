package com.his.hr;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.dict.DictService;
import com.his.hr.HrEntities.*;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.StaffService;
import com.his.org.StaffService.StaffVO;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 人员档案（OPS-04）：在组织机构人员（姓名、科室、类别、职称、执业证书）之外补充学历、用工形式、合同、护士层级与各类证书；
 * 合同、证书在参数 hr.warnDays 天内到期或已过期时预警（执业证书预警沿用组织机构的执业证书有效期）。
 */
@Service
public class HrProfileService {
    public record ProfileForm(String education, String degree, String school, String major, LocalDate gradDate, String employType, LocalDate workStart,
                              LocalDate contractStart, LocalDate contractEnd, LocalDate titleDate, String nurseLevel, String remark) {}
    public record CertForm(Long staffId, String certType, String certName, String certNo, String issuer, LocalDate issuedOn, LocalDate expiresOn,
                           String remark) {}
    public record CertVO(Long id, Long staffId, String certType, String certName, String certNo, String issuer, LocalDate issuedOn, LocalDate expiresOn,
                         String remark, String status, Long daysLeft) {}
    public record Row(Long staffId, String code, String name, String nameEn, Long deptId, String deptName, String deptNameEn, String staffType,
                      String titleCode, String gender, LocalDate entryDate, Integer status, String licenseStatus, Long licenseDaysLeft, LocalDate licenseExpiry,
                      String education, String degree, String employType, LocalDate workStart, LocalDate contractEnd, String contractStatus,
                      Long contractDaysLeft, String nurseLevel, int certCount, int certWarnCount, boolean warn) {}
    public record Detail(Row row, ProfileForm profile, List<CertVO> certs) {}
    public record Summary(int total, int contractWarn, int certWarn, int licenseWarn, int noProfile) {}
    public record ListResult(PageResult<Row> page, Summary summary, int warnDays) {}

    private final ProfileMapper profiles;
    private final CertMapper certs;
    private final StaffService staff;
    private final DeptService depts;
    private final DictService dict;
    private final ParamService params;

    public HrProfileService(ProfileMapper profiles, CertMapper certs, StaffService staff, DeptService depts, DictService dict, ParamService params) {
        this.profiles = profiles; this.certs = certs; this.staff = staff; this.depts = depts; this.dict = dict; this.params = params;
    }

    int warnDays() { return Math.max(0, params.getInt("hr.warnDays", 30)); }

    /** VALID / EXPIRING / EXPIRED / NONE（无到期日）。 */
    static String status(LocalDate expires, LocalDate today, int warnDays) {
        if (expires == null) return "NONE";
        if (expires.isBefore(today)) return "EXPIRED";
        return ChronoUnit.DAYS.between(today, expires) <= warnDays ? "EXPIRING" : "VALID";
    }

    private static Long daysLeft(LocalDate d, LocalDate today) { return d == null ? null : ChronoUnit.DAYS.between(today, d); }
    private static boolean warn(String s) { return "EXPIRING".equals(s) || "EXPIRED".equals(s); }

    /** 列表：warnOnly = 只看有到期预警的（合同、证书、执业证书）。 */
    public ListResult list(String keyword, Long deptId, String staffType, String employType, Integer status, boolean warnOnly, long page, long size) {
        LocalDate today = LocalDate.now();
        int wd = warnDays();
        List<StaffVO> all = staff.listAll(keyword, deptId, staffType, status);
        Set<Long> ids = new HashSet<>();
        all.forEach(s -> ids.add(s.id()));
        Map<Long, Profile> pm = new HashMap<>();
        Map<Long, List<Cert>> cm = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Profile p : profiles.selectList(new LambdaQueryWrapper<Profile>().in(Profile::getStaffId, ids))) pm.put(p.getStaffId(), p);
            for (Cert c : certs.selectList(new LambdaQueryWrapper<Cert>().in(Cert::getStaffId, ids))) cm.computeIfAbsent(c.getStaffId(), k -> new ArrayList<>()).add(c);
        }
        Map<Long, Dept> dm = new HashMap<>();
        depts.list(null, false).forEach(d -> dm.put(d.getId(), d));
        List<Row> rows = new ArrayList<>();
        int cw = 0, ctw = 0, lw = 0, np = 0;
        for (StaffVO s : all) {
            Profile p = pm.get(s.id());
            if (employType != null && !employType.isBlank() && (p == null || !employType.equals(p.getEmployType()))) continue;
            Row r = row(s, p, cm.getOrDefault(s.id(), List.of()), dm, today, wd);
            if (warnOnly && !r.warn()) continue;
            rows.add(r);
            if (warn(r.contractStatus())) cw++;
            if (r.certWarnCount() > 0) ctw++;
            if (warn(r.licenseStatus())) lw++;
            if (p == null) np++;
        }
        long sz = Math.min(Math.max(size, 1), 200), pg = Math.max(page, 1);
        int from = (int) Math.min((pg - 1) * sz, rows.size()), to = (int) Math.min(from + sz, rows.size());
        return new ListResult(new PageResult<>(rows.size(), (int) pg, (int) sz, rows.subList(from, to)), new Summary(rows.size(), cw, ctw, lw, np), wd);
    }

    /** 全部（不分页），供导出。 */
    public List<Row> all(String keyword, Long deptId, String staffType, String employType, Integer status, boolean warnOnly) {
        return list(keyword, deptId, staffType, employType, status, warnOnly, 1, Integer.MAX_VALUE).page().records();
    }

    private Row row(StaffVO s, Profile p, List<Cert> cs, Map<Long, Dept> dm, LocalDate today, int wd) {
        Dept d = s.deptId() == null ? null : dm.get(s.deptId());
        int certWarn = (int) cs.stream().filter(c -> warn(status(c.getExpiresOn(), today, wd))).count();
        String cst = p == null ? "NONE" : status(p.getContractEnd(), today, wd);
        boolean w = warn(cst) || certWarn > 0 || warn(s.licenseStatus());
        return new Row(s.id(), s.code(), s.name(), s.nameEn(), s.deptId(), d == null ? null : d.getName(), d == null ? null : d.getNameEn(), s.staffType(),
                s.titleCode(), s.genderCode(), s.entryDate(), s.status(), s.licenseStatus(), s.licenseDaysLeft(), s.licenseExpiry(),
                p == null ? null : p.getEducation(), p == null ? null : p.getDegree(), p == null ? null : p.getEmployType(), p == null ? null : p.getWorkStart(),
                p == null ? null : p.getContractEnd(), cst, p == null ? null : daysLeft(p.getContractEnd(), today), p == null ? null : p.getNurseLevel(),
                cs.size(), certWarn, w);
    }

    public Detail detail(Long staffId) {
        StaffVO s = staff.findVO(staffId);
        if (s == null) throw new BizException("hr.staffNotFound");
        LocalDate today = LocalDate.now();
        int wd = warnDays();
        Profile p = profiles.selectOne(new LambdaQueryWrapper<Profile>().eq(Profile::getStaffId, staffId));
        List<Cert> cs = certs.selectList(new LambdaQueryWrapper<Cert>().eq(Cert::getStaffId, staffId).orderByAsc(Cert::getExpiresOn));
        Map<Long, Dept> dm = new HashMap<>();
        if (s.deptId() != null) { try { dm.put(s.deptId(), depts.get(s.deptId())); } catch (BizException ignored) { } }
        ProfileForm pf = p == null ? null : new ProfileForm(p.getEducation(), p.getDegree(), p.getSchool(), p.getMajor(), p.getGradDate(), p.getEmployType(),
                p.getWorkStart(), p.getContractStart(), p.getContractEnd(), p.getTitleDate(), p.getNurseLevel(), p.getRemark());
        return new Detail(row(s, p, cs, dm, today, wd), pf, cs.stream().map(c -> certVO(c, today, wd)).toList());
    }

    private CertVO certVO(Cert c, LocalDate today, int wd) {
        return new CertVO(c.getId(), c.getStaffId(), c.getCertType(), c.getCertName(), c.getCertNo(), c.getIssuer(), c.getIssuedOn(), c.getExpiresOn(),
                c.getRemark(), status(c.getExpiresOn(), today, wd), daysLeft(c.getExpiresOn(), today));
    }

    private void dictCheck(String type, String code) {
        if (code != null && !code.isBlank() && !dict.exists(type, code)) throw new BizException("hr.dictInvalid", code);
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private static void len(String s, int max) { if (s != null && s.length() > max) throw new BizException("hr.tooLong", max); }

    @Transactional
    public Detail saveProfile(Long staffId, ProfileForm f) {
        if (staff.findVO(staffId) == null) throw new BizException("hr.staffNotFound");
        if (f == null) throw new BizException("error.validation");
        dictCheck("HR_EDUCATION", f.education()); dictCheck("HR_DEGREE", f.degree()); dictCheck("HR_EMPLOY_TYPE", f.employType());
        dictCheck("HR_NURSE_LEVEL", f.nurseLevel());
        len(f.school(), 100); len(f.major(), 100); len(f.remark(), 500);
        if (f.contractStart() != null && f.contractEnd() != null && f.contractEnd().isBefore(f.contractStart())) throw new BizException("hr.contractOrder");
        LocalDate today = LocalDate.now();
        if (f.gradDate() != null && f.gradDate().isAfter(today)) throw new BizException("hr.futureDate");
        if (f.workStart() != null && f.workStart().isAfter(today)) throw new BizException("hr.futureDate");
        if (f.titleDate() != null && f.titleDate().isAfter(today)) throw new BizException("hr.futureDate");
        Profile p = profiles.selectOne(new LambdaQueryWrapper<Profile>().eq(Profile::getStaffId, staffId));
        boolean isNew = p == null;
        if (isNew) { p = new Profile(); p.setStaffId(staffId); }
        p.setEducation(blank(f.education())); p.setDegree(blank(f.degree())); p.setSchool(blank(f.school())); p.setMajor(blank(f.major()));
        p.setGradDate(f.gradDate()); p.setEmployType(blank(f.employType())); p.setWorkStart(f.workStart()); p.setContractStart(f.contractStart());
        p.setContractEnd(f.contractEnd()); p.setTitleDate(f.titleDate()); p.setNurseLevel(blank(f.nurseLevel())); p.setRemark(blank(f.remark()));
        if (isNew) profiles.insert(p);
        else if (profiles.updateById(p) == 0) throw new BizException("error.concurrentUpdate");
        return detail(staffId);
    }

    private void validate(CertForm f) {
        if (f == null || f.staffId() == null || staff.findVO(f.staffId()) == null) throw new BizException("hr.staffNotFound");
        if (f.certType() == null || !dict.exists("HR_CERT_TYPE", f.certType())) throw new BizException("hr.certTypeInvalid");
        len(f.certName(), 100); len(f.certNo(), 64); len(f.issuer(), 100); len(f.remark(), 200);
        if (f.issuedOn() != null && f.expiresOn() != null && f.expiresOn().isBefore(f.issuedOn())) throw new BizException("hr.certOrder");
        if (f.issuedOn() != null && f.issuedOn().isAfter(LocalDate.now())) throw new BizException("hr.futureDate");
    }

    private void fill(Cert c, CertForm f) {
        c.setStaffId(f.staffId()); c.setCertType(f.certType()); c.setCertName(blank(f.certName())); c.setCertNo(blank(f.certNo()));
        c.setIssuer(blank(f.issuer())); c.setIssuedOn(f.issuedOn()); c.setExpiresOn(f.expiresOn()); c.setRemark(blank(f.remark()));
    }

    @Transactional
    public CertVO addCert(CertForm f) {
        validate(f);
        Cert c = new Cert();
        fill(c, f);
        certs.insert(c);
        return certVO(certs.selectById(c.getId()), LocalDate.now(), warnDays());
    }

    @Transactional
    public CertVO updateCert(Long id, CertForm f) {
        validate(f);
        Cert c = certs.selectById(id);
        if (c == null) throw new BizException("hr.certNotFound");
        if (!c.getStaffId().equals(f.staffId())) throw new BizException("hr.certNotFound");
        fill(c, f);
        if (certs.updateById(c) == 0) throw new BizException("error.concurrentUpdate");
        return certVO(certs.selectById(id), LocalDate.now(), warnDays());
    }

    @Transactional
    public void deleteCert(Long id) {
        if (certs.selectById(id) == null) throw new BizException("hr.certNotFound");
        certs.deleteById(id);
    }

    /** 护士层级（排班表显示）。 */
    public Map<Long, String> nurseLevels(Collection<Long> staffIds) {
        Map<Long, String> m = new HashMap<>();
        if (staffIds == null || staffIds.isEmpty()) return m;
        for (Profile p : profiles.selectList(new LambdaQueryWrapper<Profile>().in(Profile::getStaffId, staffIds)))
            if (p.getNurseLevel() != null) m.put(p.getStaffId(), p.getNurseLevel());
        return m;
    }
}

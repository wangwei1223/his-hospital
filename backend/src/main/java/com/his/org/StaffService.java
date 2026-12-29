package com.his.org;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.common.util.IdCard;
import com.his.common.util.Masking;
import com.his.common.util.Pinyin;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

@Service
public class StaffService {
    static final Set<String> TYPES = Set.of("DOCTOR", "NURSE", "PHARMACIST", "TECHNICIAN", "CASHIER", "ADMIN", "OTHER");
    /** 执业证书到期预警天数（PLT-02）。 */
    public static final int LICENSE_WARN_DAYS = 30;
    private final OrgMappers.StaffMapper mapper;
    private final SeqService seq;
    private final SmCrypto crypto;

    public StaffService(OrgMappers.StaffMapper mapper, SeqService seq, SmCrypto crypto) {
        this.mapper = mapper; this.seq = seq; this.crypto = crypto;
    }

    /** 对外展示的人员信息：敏感字段脱敏。licenseStatus：VALID / EXPIRING / EXPIRED / NONE */
    public record StaffVO(Long id, String code, String name, String nameEn, String genderCode, LocalDate birthDate,
                          Long deptId, String staffType, String titleCode, String licenseNo, LocalDate licenseExpiry,
                          String licenseStatus, Long licenseDaysLeft, String idNoMasked, String phoneMasked,
                          LocalDate entryDate, Integer status, String abxLevel) {}

    public record StaffForm(String name, String nameEn, String genderCode, LocalDate birthDate, Long deptId,
                            String staffType, String titleCode, String licenseNo, LocalDate licenseExpiry,
                            String idNo, String phone, LocalDate entryDate) {}

    public PageResult<StaffVO> page(PageQuery q, String keyword, Long deptId, String staffType, Integer status) {
        var w = new LambdaQueryWrapper<Staff>()
                .and(keyword != null && !keyword.isBlank(), x -> x.like(Staff::getName, keyword).or()
                        .like(Staff::getCode, keyword).or().like(Staff::getPinyin, keyword.toUpperCase()))
                .eq(deptId != null, Staff::getDeptId, deptId)
                .eq(staffType != null && !staffType.isBlank(), Staff::getStaffType, staffType)
                .eq(status != null, Staff::getStatus, status)
                .orderByAsc(Staff::getCode);
        return PageResult.of(mapper.selectPage(q.toPage(), w), this::toVO);
    }

    /** 下拉选择用：在职人员。 */
    public List<StaffVO> options(String staffType, Long deptId) {
        return mapper.selectList(new LambdaQueryWrapper<Staff>()
                .eq(Staff::getStatus, 1)
                .eq(staffType != null && !staffType.isBlank(), Staff::getStaffType, staffType)
                .eq(deptId != null, Staff::getDeptId, deptId)
                .orderByAsc(Staff::getCode)).stream().map(this::toVO).toList();
    }

    /** 全部人员（含停用），供人事档案列表；人数在数百以内。 */
    public List<StaffVO> listAll(String keyword, Long deptId, String staffType, Integer status) {
        return mapper.selectList(new LambdaQueryWrapper<Staff>()
                .and(keyword != null && !keyword.isBlank(), x -> x.like(Staff::getName, keyword).or()
                        .like(Staff::getCode, keyword).or().like(Staff::getPinyin, keyword.toUpperCase()))
                .eq(deptId != null, Staff::getDeptId, deptId)
                .eq(staffType != null && !staffType.isBlank(), Staff::getStaffType, staffType)
                .eq(status != null, Staff::getStatus, status)
                .orderByAsc(Staff::getCode)).stream().map(this::toVO).toList();
    }

    /** 按 ID 取人员（含停用），不存在返回 null。 */
    public StaffVO findVO(Long id) {
        Staff s = id == null ? null : mapper.selectById(id);
        return s == null ? null : toVO(s);
    }

    /** 各科室在职人数（启用状态），供成本分摊。 */
    public java.util.Map<Long, Integer> activeCountByDept() {
        java.util.Map<Long, Integer> m = new java.util.HashMap<>();
        for (Staff s : mapper.selectList(new LambdaQueryWrapper<Staff>().eq(Staff::getStatus, 1).select(Staff::getId, Staff::getDeptId)))
            if (s.getDeptId() != null) m.merge(s.getDeptId(), 1, Integer::sum);
        return m;
    }

    /** 按 ID 批量取人员（含停用），供报表显示姓名。 */
    public java.util.Map<Long, Staff> byIds(java.util.Collection<Long> ids) {
        java.util.Map<Long, Staff> m = new java.util.HashMap<>();
        if (ids == null || ids.isEmpty()) return m;
        mapper.selectByIds(ids).forEach(s -> m.put(s.getId(), s));
        return m;
    }

    public Staff get(Long id) {
        Staff s = mapper.selectById(id);
        if (s == null) throw BizException.notFound("staff");
        return s;
    }

    /** 执业资格是否有效：医生、药师、护士必须有未过期的执业证书，后续开医嘱/处方前调用。 */
    public boolean isLicenseValid(Long staffId) {
        Staff s = mapper.selectById(staffId);
        return s != null && Integer.valueOf(1).equals(s.getStatus()) && s.getLicenseExpiry() != null
                && !s.getLicenseExpiry().isBefore(LocalDate.now());
    }

    /** 按身份证号查重（摘要比对）。 */
    public boolean existsByIdNo(String idNo) {
        String v = IdCard.normalize(idNo);
        return !v.isEmpty() && mapper.exists(new LambdaQueryWrapper<Staff>().eq(Staff::getIdNoHash, crypto.hash(v)));
    }

    public boolean existsByNameInDept(String name, Long deptId) {
        return mapper.exists(new LambdaQueryWrapper<Staff>().eq(Staff::getName, name.trim()).eq(deptId != null, Staff::getDeptId, deptId));
    }

    @Transactional
    public StaffVO save(Long id, StaffForm f) {
        if (f.name() == null || f.name().isBlank()) throw new BizException("error.validation", "name");
        if (!TYPES.contains(f.staffType())) throw new BizException("error.validation", "staffType");
        Staff s = id == null ? new Staff() : get(id);
        if (id == null) {
            s.setCode(seq.next(SeqService.STAFF_CODE));
            s.setStatus(1);
        }
        s.setName(f.name().trim());
        s.setNameEn(f.nameEn());
        s.setPinyin(Pinyin.initials(s.getName()));
        s.setGenderCode(f.genderCode());
        s.setBirthDate(f.birthDate());
        s.setDeptId(f.deptId());
        s.setStaffType(f.staffType());
        s.setTitleCode(f.titleCode());
        s.setLicenseNo(f.licenseNo());
        s.setLicenseExpiry(f.licenseExpiry());
        s.setEntryDate(f.entryDate());
        // 敏感字段：传入空字符串表示清空，传 null 表示不修改
        if (f.idNo() != null) {
            String v = IdCard.normalize(f.idNo());
            if (!v.isEmpty() && !IdCard.isValid(v)) throw new BizException("patient.invalidIdNo");
            s.setIdNoEnc(v.isEmpty() ? null : crypto.encrypt(v));
            s.setIdNoHash(v.isEmpty() ? null : crypto.hash(v));
        }
        if (f.phone() != null) s.setPhoneEnc(f.phone().isBlank() ? null : crypto.encrypt(f.phone().trim()));
        if (id == null) mapper.insert(s); else mapper.updateById(s);
        return toVO(s);
    }

    @Transactional
    /** 个人抗菌药物处方权；null 表示按职称默认。 */
    public void setAbxLevel(Long id, String level) {
        if (level != null && !java.util.Set.of("NONE", "UNRESTRICTED", "RESTRICTED", "SPECIAL").contains(level))
            throw new com.his.common.exception.BizException("error.validation", "abxLevel");
        Staff s = get(id);
        s.setAbxLevel(level);
        if (mapper.updateById(s) != 1) throw new com.his.common.exception.BizException("error.concurrentUpdate");
    }

    public void setStatus(Long id, int status) {
        Staff s = get(id);
        s.setStatus(status);
        mapper.updateById(s);
    }

    /** PLT-02：执业证书缺失或已过期的人员不能开医嘱、处方，也不能审核、校对医嘱。 */
    public void requireLicensed(Staff s) {
        if (s.getLicenseExpiry() == null || s.getLicenseExpiry().isBefore(LocalDate.now()))
            throw new com.his.common.exception.BizException("org.licenseInvalid", s.getName());
    }

    public StaffVO toVO(Staff s) {
        String ls = "NONE";
        Long days = null;
        if (s.getLicenseExpiry() != null) {
            days = ChronoUnit.DAYS.between(LocalDate.now(), s.getLicenseExpiry());
            ls = days < 0 ? "EXPIRED" : days <= LICENSE_WARN_DAYS ? "EXPIRING" : "VALID";
        }
        return new StaffVO(s.getId(), s.getCode(), s.getName(), s.getNameEn(), s.getGenderCode(), s.getBirthDate(),
                s.getDeptId(), s.getStaffType(), s.getTitleCode(), s.getLicenseNo(), s.getLicenseExpiry(), ls, days,
                Masking.idNo(crypto.decrypt(s.getIdNoEnc())), Masking.phone(crypto.decrypt(s.getPhoneEnc())),
                s.getEntryDate(), s.getStatus(), s.getAbxLevel());
    }
}

package com.his.patient;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.audit.AuditService;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.common.util.IdCard;
import com.his.common.util.PhoneNo;
import com.his.common.util.Masking;
import com.his.common.util.Pinyin;
import com.his.patient.PatientDtos.*;
import com.his.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.util.*;
import java.util.function.Function;

@Service
public class PatientService {
    private static final String ID_CARD = "01";
    private final PatientMappers.PatientMapper patients;
    private final PatientMappers.AllergyMapper allergies;
    private final PatientMappers.ChangeLogMapper changes;
    private final SeqService seq;
    private final SmCrypto crypto;
    private final AuditService audit;
    private final List<PatientMergeListener> mergeListeners;
    private final com.his.system.service.UserService users;

    public PatientService(PatientMappers.PatientMapper patients, PatientMappers.AllergyMapper allergies,
                          PatientMappers.ChangeLogMapper changes, SeqService seq, SmCrypto crypto, AuditService audit,
                          List<PatientMergeListener> mergeListeners, com.his.system.service.UserService users) {
        this.patients = patients; this.allergies = allergies; this.changes = changes; this.seq = seq;
        this.crypto = crypto; this.audit = audit; this.mergeListeners = mergeListeners;
        this.users = users;
    }

    // ------------------------------------------------------------------ 查询

    /** 关键字：病历号、身份证号、手机号精确匹配；否则按姓名或拼音首码模糊匹配。 */
    public PageResult<PatientVO> search(PageQuery q, String keyword) {
        var w = new LambdaQueryWrapper<Patient>().isNull(Patient::getMergedIntoId);
        String k = keyword == null ? "" : keyword.trim();
        if (!k.isEmpty()) {
            if (k.matches("\\d{10}")) w.eq(Patient::getPatientNo, k);
            else if (k.matches("\\d{17}[\\dXx]")) w.eq(Patient::getIdNoHash, crypto.hash(IdCard.normalize(k)));
            else if (PhoneNo.isValid(k)) w.eq(Patient::getPhoneHash, crypto.hash(PhoneNo.normalize(k)));
            else if (k.matches("[A-Za-z]+")) w.likeRight(Patient::getPinyin, k.toUpperCase());
            else w.like(Patient::getName, k);
        }
        w.orderByDesc(Patient::getCreatedAt);
        return PageResult.of(patients.selectPage(q.toPage(), w), this::toVO);
    }

    public Patient get(Long id) {
        Patient p = patients.selectById(id);
        if (p == null) throw BizException.notFound("patient");
        return p;
    }

    /** 批量取档案（列表显示姓名、病历号用）。 */
    public java.util.Map<Long, Patient> mapByIds(java.util.Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return java.util.Map.of();
        return patients.selectByIds(ids).stream().collect(java.util.stream.Collectors.toMap(Patient::getId, p -> p));
    }

    public PatientDetail detail(Long id) {
        return new PatientDetail(toVO(get(id)), allergiesOf(id));
    }

    public SensitiveVO sensitive(Long id) {
        Patient p = get(id);
        audit.record("VIEW_SENSITIVE", "PATIENT", "PATIENT", String.valueOf(id), p.getPatientNo(), true, null);
        return new SensitiveVO(crypto.decrypt(p.getIdNoEnc()), crypto.decrypt(p.getPhoneEnc()),
                crypto.decrypt(p.getAddressEnc()), crypto.decrypt(p.getContactPhoneEnc()));
    }

    /**
     * 敏感信息明文，供需要保存副本的业务（如病案首页，副本同样加密存储）在服务端使用，不直接返回给前端，因此不记查看审计。
     */
    public SensitiveVO plainForRecord(Long id) {
        Patient p = get(id);
        return new SensitiveVO(crypto.decrypt(p.getIdNoEnc()), crypto.decrypt(p.getPhoneEnc()),
                crypto.decrypt(p.getAddressEnc()), crypto.decrypt(p.getContactPhoneEnc()));
    }

    /** 疑似重复档案：身份证号相同、手机号相同、或姓名+性别+出生日期相同。 */
    public List<DuplicateCandidate> findDuplicates(DuplicateCheck c, Long excludeId) {
        Map<Long, DuplicateCandidate> found = new LinkedHashMap<>();
        Function<LambdaQueryWrapper<Patient>, List<Patient>> run = w -> patients.selectList(
                w.isNull(Patient::getMergedIntoId).ne(excludeId != null, Patient::getId, excludeId).last("LIMIT 10"));
        if (c.idNo() != null && !c.idNo().isBlank())
            run.apply(new LambdaQueryWrapper<Patient>().eq(Patient::getIdNoHash, crypto.hash(IdCard.normalize(c.idNo()))))
                    .forEach(p -> found.putIfAbsent(p.getId(), new DuplicateCandidate(toVO(p), "ID_NO")));
        if (c.phone() != null && !c.phone().isBlank())
            run.apply(new LambdaQueryWrapper<Patient>().eq(Patient::getPhoneHash, crypto.hash(PhoneNo.normalize(c.phone()))))
                    .forEach(p -> found.putIfAbsent(p.getId(), new DuplicateCandidate(toVO(p), "PHONE")));
        if (c.name() != null && !c.name().isBlank() && c.birthDate() != null && c.genderCode() != null)
            run.apply(new LambdaQueryWrapper<Patient>().eq(Patient::getName, c.name().trim())
                            .eq(Patient::getBirthDate, c.birthDate()).eq(Patient::getGenderCode, c.genderCode()))
                    .forEach(p -> found.putIfAbsent(p.getId(), new DuplicateCandidate(toVO(p), "NAME_BIRTH")));
        return new ArrayList<>(found.values());
    }

    // ------------------------------------------------------------------ 建档与修改

    @Transactional
    public PatientVO create(PatientForm f) {
        Patient p = new Patient();
        p.setStatus(1);
        apply(p, f, true);
        // 建档时的过敏信息：有过敏必须至少一条记录；"无已知过敏"不能同时有记录
        List<AllergyForm> list = f.allergies() == null ? List.of() : f.allergies();
        String status = f.allergyStatus() == null || f.allergyStatus().isBlank() ? (list.isEmpty() ? UNKNOWN : HAS) : f.allergyStatus();
        if (!Set.of(UNKNOWN, NONE, HAS).contains(status)) throw new BizException("error.validation", "allergyStatus");
        if (HAS.equals(status) != !list.isEmpty()) throw new BizException(HAS.equals(status) ? "patient.allergyRequired" : "patient.allergyExists");
        list.forEach(this::checkAllergy);
        p.setAllergyStatus(status);
        p.setAllergyFlag(HAS.equals(status) ? 1 : 0);
        // 校验通过后再取病历号，避免校验失败浪费号码
        p.setPatientNo(seq.next(SeqService.PATIENT_NO));
        patients.insert(p);
        log(p.getId(), "CREATE", null, null, null, null);
        for (AllergyForm a : list) insertAllergy(p.getId(), a);
        return toVO(p);
    }

    @Transactional
    public PatientVO update(Long id, PatientForm f) {
        Patient p = get(id);
        if (p.getMergedIntoId() != null) throw new BizException("patient.merged");
        Patient before = copy(p);
        boolean wasTemp = Integer.valueOf(1).equals(p.getTemporary());
        apply(p, f, false);
        // PAT-03：正式档的身份信息更正须填写原因（临时档补录身份不需要）
        if (!wasTemp && identityChanged(before, p) && (f.reason() == null || f.reason().isBlank()))
            throw new BizException("patient.reasonRequired");
        patients.updateById(p);
        diff(before, p, f.reason());
        if (wasTemp && p.getTemporary() == 0) log(id, "TO_FORMAL", null, null, null, f.reason());
        return toVO(p);
    }

    /** 把表单写入实体：证件校验、由身份证推导出生日期与性别、查重、加密。 */
    private void apply(Patient p, PatientForm f, boolean creating) {
        p.setName(f.name().trim());
        p.setPinyin(Pinyin.initials(p.getName()));

        if (f.idNo() != null) {
            String idNo = IdCard.normalize(f.idNo());
            String idType = idNo.isEmpty() ? null : (f.idTypeCode() == null || f.idTypeCode().isBlank() ? ID_CARD : f.idTypeCode());
            if (!idNo.isEmpty() && ID_CARD.equals(idType)) {
                if (!IdCard.isValid(idNo)) throw new BizException("patient.invalidIdNo");
                LocalDate birth = IdCard.birthDate(idNo);
                String gender = IdCard.genderCode(idNo);
                if (f.birthDate() != null && !f.birthDate().equals(birth)) throw new BizException("patient.idNoBirthMismatch");
                if (f.genderCode() != null && !f.genderCode().isBlank() && !f.genderCode().equals(gender)
                        && !"0".equals(f.genderCode()) && !"9".equals(f.genderCode()))
                    throw new BizException("patient.idNoGenderMismatch");
                p.setBirthDate(birth);
                p.setGenderCode(gender);
            }
            String hash = idNo.isEmpty() ? null : crypto.hash(idNo);
            if (hash != null) {
                Patient dup = patients.selectOne(new LambdaQueryWrapper<Patient>().eq(Patient::getIdNoHash, hash)
                        .isNull(Patient::getMergedIntoId).ne(!creating, Patient::getId, p.getId()).last("LIMIT 1"));
                if (dup != null) throw new BizException(HttpStatus.CONFLICT, "patient.duplicateIdNo", dup.getPatientNo(), dup.getName());
            }
            p.setIdTypeCode(idType);
            p.setIdNoEnc(idNo.isEmpty() ? null : crypto.encrypt(idNo));
            p.setIdNoHash(hash);
        }
        // 持居民身份证的患者，性别和出生日期以证件为准；其余取表单值
        boolean idCardBased = ID_CARD.equals(p.getIdTypeCode()) && p.getIdNoHash() != null;
        if (!idCardBased) {
            if (f.genderCode() != null && !f.genderCode().isBlank()) p.setGenderCode(f.genderCode());
            if (f.birthDate() != null) p.setBirthDate(f.birthDate());
        }
        if (p.getGenderCode() == null) throw new BizException("error.validation", "genderCode");
        if (p.getBirthDate() != null && p.getBirthDate().isAfter(LocalDate.now())) throw new BizException("patient.birthInFuture");

        if (f.phone() != null) {
            String ph = PhoneNo.normalize(f.phone());
            if (!ph.isEmpty() && !PhoneNo.isValid(ph)) throw new BizException("patient.invalidPhone");
            p.setPhoneEnc(ph.isEmpty() ? null : crypto.encrypt(ph));
            p.setPhoneHash(ph.isEmpty() ? null : crypto.hash(ph));
        }
        if (f.address() != null) p.setAddressEnc(f.address().isBlank() ? null : crypto.encrypt(f.address().trim()));
        if (f.contactPhone() != null) {
            String cp = PhoneNo.normalize(f.contactPhone());
            if (!cp.isEmpty() && !PhoneNo.isValid(cp)) throw new BizException("patient.invalidContactPhone");
            p.setContactPhoneEnc(cp.isEmpty() ? null : crypto.encrypt(cp));
        }

        p.setNationalityCode(blankToNull(f.nationalityCode()));
        p.setEthnicityCode(blankToNull(f.ethnicityCode()));
        p.setMaritalCode(blankToNull(f.maritalCode()));
        p.setOccupationCode(blankToNull(f.occupationCode()));
        p.setBloodAboCode(blankToNull(f.bloodAboCode()));
        p.setContactName(blankToNull(f.contactName()));
        p.setContactRelation(blankToNull(f.contactRelation()));
        p.setInsuranceType(f.insuranceType() == null || f.insuranceType().isBlank() ? "SELF" : f.insuranceType());
        p.setInsuranceNo(blankToNull(f.insuranceNo()));
        // 无证件号即为临时档（PAT-04），补录证件后自动转正式档
        p.setTemporary(p.getIdNoHash() == null ? 1 : 0);
    }

    // ------------------------------------------------------------------ 过敏史

    public List<Allergy> allergiesOf(Long patientId) {
        return allergies.selectList(new LambdaQueryWrapper<Allergy>().eq(Allergy::getPatientId, patientId)
                .orderByAsc(Allergy::getCreatedAt));
    }

    static final String UNKNOWN = "UNKNOWN", NONE = "NONE", HAS = "HAS";

    private void checkAllergy(AllergyForm f) {
        if (f == null || f.allergenName() == null || f.allergenName().isBlank() || f.allergenName().trim().length() > 100)
            throw new BizException("error.validation", "allergenName");
        if (f.allergenType() == null || !Set.of("DRUG", "FOOD", "OTHER").contains(f.allergenType())) throw new BizException("error.validation", "allergenType");
        if (f.severity() != null && !f.severity().isBlank() && !Set.of("MILD", "MODERATE", "SEVERE").contains(f.severity()))
            throw new BizException("error.validation", "severity");
        if (f.source() != null && !f.source().isBlank() && !Set.of("SELF", "RECORD", "TEST").contains(f.source()))
            throw new BizException("error.validation", "source");
        if (f.reaction() != null && f.reaction().length() > 200) throw new BizException("error.validation", "reaction");
    }

    private Allergy insertAllergy(Long patientId, AllergyForm f) {
        Allergy a = new Allergy();
        a.setPatientId(patientId);
        a.setAllergenType(f.allergenType());
        // 只有药物过敏关联药品院内码（开药时据此提示）
        a.setAllergenCode("DRUG".equals(f.allergenType()) ? blankToNull(f.allergenCode()) : null);
        a.setAllergenName(f.allergenName().trim());
        a.setReaction(blankToNull(f.reaction()));
        a.setSeverity(blankToNull(f.severity()));
        a.setSource(blankToNull(f.source()));
        allergies.insert(a);
        log(patientId, "UPDATE", "allergy", null, a.getAllergenName(), null);
        return a;
    }

    @Transactional
    public Allergy addAllergy(Long patientId, AllergyForm f) {
        Patient p = get(patientId);
        if (p.getMergedIntoId() != null) throw new BizException("patient.merged");
        checkAllergy(f);
        Allergy a = insertAllergy(patientId, f);
        p.setAllergyFlag(1);
        p.setAllergyStatus(HAS);
        patients.updateById(p);
        return a;
    }

    /** 标记"无已知过敏"（经询问确认）或改回"未询问"。有有效过敏记录时不能标记。 */
    @Transactional
    public PatientVO setAllergyStatus(Long patientId, String status) {
        if (!Set.of(UNKNOWN, NONE).contains(status)) throw new BizException("error.validation", "status");
        Patient p = get(patientId);
        if (p.getMergedIntoId() != null) throw new BizException("patient.merged");
        if (!allergiesOf(patientId).isEmpty()) throw new BizException("patient.allergyExists");
        String old = p.getAllergyStatus();
        p.setAllergyStatus(status);
        p.setAllergyFlag(0);
        patients.updateById(p);
        log(patientId, "UPDATE", "allergyStatus", old, status, null);
        return toVO(p);
    }

    /** 作废过敏记录（不物理删除）。 */
    @Transactional
    public void voidAllergy(Long patientId, Long allergyId) {
        Allergy a = allergies.selectById(allergyId);
        if (a == null || !a.getPatientId().equals(patientId)) throw BizException.notFound("allergy");
        allergies.deleteById(allergyId);
        Patient p = get(patientId);
        boolean none = allergiesOf(patientId).isEmpty();
        p.setAllergyFlag(none ? 0 : 1);
        // 最后一条作废后回到"未询问"，需要重新确认，不自动视为无过敏
        p.setAllergyStatus(none ? UNKNOWN : HAS);
        patients.updateById(p);
        log(patientId, "UPDATE", "allergy", a.getAllergenName(), null, "void");
    }

    // ------------------------------------------------------------------ 合并

    @Transactional
    public void merge(Long keepId, Long mergeId, String reason) {
        if (Objects.equals(keepId, mergeId)) throw new BizException("patient.mergeSame");
        Patient keep = get(keepId);
        Patient merged = get(mergeId);
        if (keep.getMergedIntoId() != null || merged.getMergedIntoId() != null) throw new BizException("patient.merged");
        // 过敏史并入保留档案
        for (Allergy a : allergiesOf(mergeId)) {
            a.setPatientId(keepId);
            allergies.updateById(a);
            keep.setAllergyFlag(1);
            keep.setAllergyStatus(HAS);
        }
        // 两份都没有过敏记录时，任一份确认过"无已知过敏"即保留该确认
        if (!HAS.equals(keep.getAllergyStatus()) && NONE.equals(merged.getAllergyStatus())) keep.setAllergyStatus(NONE);
        mergeListeners.forEach(l -> l.onMerge(keepId, mergeId));
        merged.setMergedIntoId(keepId);
        merged.setStatus(0);
        patients.updateById(merged);
        patients.updateById(keep);
        log(keepId, "MERGE", "mergedFrom", null, merged.getPatientNo(), reason);
        log(mergeId, "MERGE", "mergedInto", null, keep.getPatientNo(), reason);
    }

    public List<PatientChangeLog> changeLog(Long patientId) {
        List<PatientChangeLog> list = changes.selectList(new LambdaQueryWrapper<PatientChangeLog>().eq(PatientChangeLog::getPatientId, patientId)
                .orderByDesc(PatientChangeLog::getCreatedAt));
        java.util.Map<Long, String> names = users.displayNames(list.stream().map(PatientChangeLog::getCreatedBy)
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet()));
        list.forEach(l -> l.setCreatedByName(names.get(l.getCreatedBy())));
        return list;
    }

    // ------------------------------------------------------------------ 内部

    private static final List<String[]> PLAIN_FIELDS = List.of(
            new String[]{"name"}, new String[]{"genderCode"}, new String[]{"birthDate"}, new String[]{"idTypeCode"},
            new String[]{"nationalityCode"}, new String[]{"ethnicityCode"}, new String[]{"maritalCode"},
            new String[]{"occupationCode"}, new String[]{"bloodAboCode"}, new String[]{"contactName"},
            new String[]{"contactRelation"}, new String[]{"insuranceType"}, new String[]{"insuranceNo"});
    private static final List<String> SENSITIVE_FIELDS = List.of("idNoEnc", "phoneEnc", "addressEnc", "contactPhoneEnc");

    /** 身份信息：姓名、性别、出生日期、证件类型、证件号码。 */
    static final List<String> IDENTITY_FIELDS = List.of("name", "genderCode", "birthDate", "idTypeCode");

    private boolean identityChanged(Patient a, Patient b) {
        var ma = beanMap(a);
        var mb = beanMap(b);
        return IDENTITY_FIELDS.stream().anyMatch(k -> !Objects.equals(ma.get(k), mb.get(k)))
                || !Objects.equals(crypto.decrypt(a.getIdNoEnc()), crypto.decrypt(b.getIdNoEnc()));
    }

    /** 记录字段级变更；敏感字段只记“已修改”，不落明文。 */
    private void diff(Patient a, Patient b, String reason) {
        var ma = beanMap(a);
        var mb = beanMap(b);
        for (String[] f : PLAIN_FIELDS) {
            Object x = ma.get(f[0]), y = mb.get(f[0]);
            if (!Objects.equals(x, y)) log(b.getId(), "UPDATE", f[0], str(x), str(y), reason);
        }
        for (String f : SENSITIVE_FIELDS) {
            String x = (String) ma.get(f), y = (String) mb.get(f);
            boolean changed = !Objects.equals(crypto.decrypt(x), crypto.decrypt(y));
            if (changed) log(b.getId(), "UPDATE", f.replace("Enc", ""), "***", "***", reason);
        }
    }

    private static Map<String, Object> beanMap(Patient p) {
        Map<String, Object> m = new HashMap<>();
        m.put("name", p.getName()); m.put("genderCode", p.getGenderCode()); m.put("birthDate", p.getBirthDate());
        m.put("idTypeCode", p.getIdTypeCode()); m.put("nationalityCode", p.getNationalityCode());
        m.put("ethnicityCode", p.getEthnicityCode()); m.put("maritalCode", p.getMaritalCode());
        m.put("occupationCode", p.getOccupationCode()); m.put("bloodAboCode", p.getBloodAboCode());
        m.put("contactName", p.getContactName()); m.put("contactRelation", p.getContactRelation());
        m.put("insuranceType", p.getInsuranceType()); m.put("insuranceNo", p.getInsuranceNo());
        m.put("idNoEnc", p.getIdNoEnc()); m.put("phoneEnc", p.getPhoneEnc());
        m.put("addressEnc", p.getAddressEnc()); m.put("contactPhoneEnc", p.getContactPhoneEnc());
        return m;
    }

    private static Patient copy(Patient p) {
        Patient c = new Patient();
        org.springframework.beans.BeanUtils.copyProperties(p, c);
        return c;
    }

    private void log(Long patientId, String type, String field, String oldV, String newV, String reason) {
        PatientChangeLog l = new PatientChangeLog();
        l.setOrgId(CurrentUser.orgIdOr(1L));
        l.setPatientId(patientId);
        l.setChangeType(type);
        l.setFieldName(field);
        l.setOldValue(oldV);
        l.setNewValue(newV);
        l.setReason(reason);
        l.setCreatedBy(CurrentUser.idOrNull());
        l.setCreatedAt(LocalDateTime.now());
        changes.insert(l);
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }
    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    /** 患者主索引（应急服务器同步用）：不含明文证件号、手机号，只带检索用的哈希与脱敏值；已合并、已停用的不含。 */
    public record IndexRow(Long id, String patientNo, String name, String pinyin, String genderCode, LocalDate birthDate, String idNoHash,
                           String phoneHash, String idNoMasked, String phoneMasked, String insuranceNo, boolean allergy, boolean temporary) {}

    public List<IndexRow> syncIndex() {
        return patients.selectList(new LambdaQueryWrapper<Patient>().isNull(Patient::getMergedIntoId).eq(Patient::getStatus, 1)).stream()
                .map(p -> new IndexRow(p.getId(), p.getPatientNo(), p.getName(), p.getPinyin(), p.getGenderCode(), p.getBirthDate(), p.getIdNoHash(),
                        p.getPhoneHash(), Masking.idNo(crypto.decrypt(p.getIdNoEnc())), Masking.phone(crypto.decrypt(p.getPhoneEnc())),
                        p.getInsuranceNo(), Integer.valueOf(1).equals(p.getAllergyFlag()), Integer.valueOf(1).equals(p.getTemporary())))
                .toList();
    }

    public PatientVO toVO(Patient p) {
        return new PatientVO(p.getId(), p.getPatientNo(), p.getName(), p.getGenderCode(), p.getBirthDate(),
                age(p.getBirthDate()), p.getIdTypeCode(),
                Masking.idNo(crypto.decrypt(p.getIdNoEnc())), Masking.phone(crypto.decrypt(p.getPhoneEnc())),
                Masking.address(crypto.decrypt(p.getAddressEnc())), p.getNationalityCode(), p.getEthnicityCode(),
                p.getMaritalCode(), p.getOccupationCode(), p.getBloodAboCode(), p.getContactName(),
                p.getContactRelation(), Masking.phone(crypto.decrypt(p.getContactPhoneEnc())), p.getInsuranceType(),
                p.getInsuranceNo(), Integer.valueOf(1).equals(p.getAllergyFlag()), p.getAllergyStatus(),
                Integer.valueOf(1).equals(p.getTemporary()), p.getMergedIntoId(), p.getStatus(), p.getCreatedAt());
    }

    /**
     * 年龄表示（病案首页口径）：满 1 岁按“岁”，不满 1 岁按“月”，不满 1 月按“天”。
     * 返回 "35Y" / "8M" / "12D"，由前端按语言显示。
     */
    public static String age(LocalDate birth) {
        if (birth == null) return null;
        Period p = Period.between(birth, LocalDate.now());
        if (p.getYears() >= 1) return p.getYears() + "Y";
        if (p.getMonths() >= 1) return p.getMonths() + "M";
        return p.getDays() + "D";
    }
}

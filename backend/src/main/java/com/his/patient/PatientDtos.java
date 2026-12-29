package com.his.patient;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class PatientDtos {
    private PatientDtos() {}

    /** 建档/修改表单。敏感字段为 null 表示不修改，空字符串表示清空。 */
    public record PatientForm(
            @NotBlank @Size(max = 50) String name,
            String genderCode,
            LocalDate birthDate,
            String idTypeCode,
            String idNo,
            String phone,
            String address,
            String nationalityCode,
            String ethnicityCode,
            String maritalCode,
            String occupationCode,
            String bloodAboCode,
            String contactName,
            String contactRelation,
            String contactPhone,
            String insuranceType,
            String insuranceNo,
            String reason,
            /** 仅建档时使用：过敏状态与过敏记录（修改档案时在详情中维护） */
            String allergyStatus,
            List<AllergyForm> allergies) {}

    /** 列表与详情：敏感字段脱敏。 */
    public record PatientVO(Long id, String patientNo, String name, String genderCode, LocalDate birthDate,
                            String age, String idTypeCode, String idNoMasked, String phoneMasked, String addressMasked,
                            String nationalityCode, String ethnicityCode, String maritalCode, String occupationCode,
                            String bloodAboCode, String contactName, String contactRelation, String contactPhoneMasked,
                            String insuranceType, String insuranceNo, boolean allergy, String allergyStatus, boolean temporary,
                            Long mergedIntoId, Integer status, LocalDateTime createdAt) {}

    /** 明文敏感信息，仅授权用户查看，每次查看记审计。 */
    public record SensitiveVO(String idNo, String phone, String address, String contactPhone) {}

    public record DuplicateCandidate(PatientVO patient, String reason) {}

    public record DuplicateCheck(String name, String genderCode, LocalDate birthDate, String idNo, String phone) {}

    public record AllergyForm(@NotBlank String allergenType, String allergenCode, @NotBlank String allergenName,
                              String reaction, String severity, String source) {}

    public record AllergyStatusForm(@NotBlank String status) {}

    public record MergeForm(Long keepId, Long mergeId, @NotBlank String reason) {}

    public record PatientDetail(PatientVO patient, List<Allergy> allergies) {}

    // ---------- 病史 ----------
    public record HistoryForm(String category, String itemCode, String itemName, String relation, String occurTime,
                              Boolean chronic, String detail) {}
    public record DeniedForm(String category, Boolean denied) {}
    public record ProfileForm(String smoking, String smokingDetail, String drinking, String drinkingDetail, String personalNote,
                              Integer pregnancies, Integer births, String obstetricNote, Integer menarcheAge, String cycleDays,
                              String periodDays, LocalDate lmp, Boolean menopause, Integer menopauseAge, String menstrualNote) {}
    public record HealthVO(List<PatientHistory> history, HealthProfile profile, List<String> denied) {}
}

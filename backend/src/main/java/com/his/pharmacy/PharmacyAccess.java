package com.his.pharmacy;

import com.his.clinical.ClinicalEntities;
import com.his.common.exception.BizException;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;

/** 药房范围：用户的数据范围（sys_user_scope）包含该药房才能操作；未设范围的不限。发药药房按处方类别取参数。 */
@Component
public class PharmacyAccess {
    public static final String UNIT_TYPE = "PHARMACY";
    private final DeptService depts;
    private final ParamService params;

    public PharmacyAccess(DeptService depts, ParamService params) { this.depts = depts; this.params = params; }

    public record PharmacyVO(Long id, String code, String name, String nameEn) {}

    public List<PharmacyVO> mine() {
        return depts.list(UNIT_TYPE, true).stream().filter(d -> allowed(d.getId()))
                .map(d -> new PharmacyVO(d.getId(), d.getCode(), d.getName(), d.getNameEn())).toList();
    }

    public boolean allowed(Long pharmacyId) {
        SessionUser u = CurrentUser.getOrNull();
        if (u == null || u.scopeDeptIds() == null || u.scopeDeptIds().isEmpty()) return true;
        return u.scopeDeptIds().contains(pharmacyId);
    }

    /** 校验药房存在且当前用户有权操作。 */
    public Dept require(Long pharmacyId) {
        if (pharmacyId == null) throw new BizException("pharmacy.selectPharmacy");
        Dept d = depts.get(pharmacyId);
        if (!UNIT_TYPE.equals(d.getUnitType())) throw new BizException("pharmacy.notPharmacy", d.getName());
        if (!allowed(pharmacyId)) throw new BizException(HttpStatus.FORBIDDEN, "pharmacy.noAccess");
        return d;
    }

    /** 处方的发药药房；未配置时返回 null。 */
    public Dept forKind(String rxKind) {
        String code = ClinicalEntities.Prescription.HERBAL.equals(rxKind)
                ? params.get("pha.herbalPharmacy", "P0402") : params.get("pha.westernPharmacy", "P0400");
        Dept d = code == null || code.isBlank() ? null : depts.findByCode(code.trim());
        return d != null && UNIT_TYPE.equals(d.getUnitType()) && Integer.valueOf(1).equals(d.getStatus()) ? d : null;
    }

    public Dept requireForKind(String rxKind) {
        Dept d = forKind(rxKind);
        if (d == null) throw new BizException("pharmacy.notConfigured");
        return d;
    }

    public String name(Long pharmacyId) {
        try { return depts.get(pharmacyId).getName(); } catch (BizException e) { return null; }
    }

    public String nameEn(Long pharmacyId) {
        try { return depts.get(pharmacyId).getNameEn(); } catch (BizException e) { return null; }
    }

    /** PRE 收费前审方 / POST 收费后在药房审方。 */
    public boolean preReview() { return !"POST".equalsIgnoreCase(params.get("pha.reviewMode", "PRE")); }

    public int validDays() { return Math.max(1, params.getInt("pha.rxValidDays", 1)); }
}

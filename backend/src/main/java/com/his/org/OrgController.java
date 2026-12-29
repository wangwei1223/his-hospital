package com.his.org;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.org.StaffService.StaffForm;
import com.his.org.StaffService.StaffVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/org")
public class OrgController {
    private final OrgMappers.InstitutionMapper institutions;
    private final DeptService depts;
    private final StaffService staff;

    public OrgController(OrgMappers.InstitutionMapper institutions, DeptService depts, StaffService staff) {
        this.institutions = institutions; this.depts = depts; this.staff = staff;
    }

    // ---------- 机构 ----------
    public record InstitutionForm(@NotBlank String name, String nameEn, String shortName, String grade,
                                  String hospType, String ownership, String address, String phone) {}

    @GetMapping("/institution")
    public ApiResult<Institution> institution() { return ApiResult.ok(institutions.selectById(1L)); }

    @PutMapping("/institution")
    @PreAuthorize("hasAuthority('org:institution')")
    @Audited(action = "UPDATE", module = "ORG", targetType = "INSTITUTION")
    public ApiResult<Void> updateInstitution(@Valid @RequestBody InstitutionForm f) {
        Institution i = institutions.selectById(1L);
        if (i == null) throw BizException.notFound("institution");
        i.setName(f.name()); i.setNameEn(f.nameEn()); i.setShortName(f.shortName()); i.setGrade(f.grade());
        i.setHospType(f.hospType()); i.setOwnership(f.ownership()); i.setAddress(f.address()); i.setPhone(f.phone());
        i.setUpdatedAt(LocalDateTime.now());
        institutions.updateById(i);
        return ApiResult.ok();
    }

    // ---------- 科室 ----------
    /** 所有登录用户可读（下拉框使用）。 */
    @GetMapping("/depts")
    public ApiResult<List<Dept>> depts(@RequestParam(required = false) String unitType,
                                       @RequestParam(defaultValue = "true") boolean activeOnly) {
        return ApiResult.ok(depts.list(unitType, activeOnly));
    }

    @PostMapping("/depts")
    @PreAuthorize("hasAuthority('org:dept')")
    @Audited(action = "CREATE", module = "ORG", targetType = "DEPT")
    public ApiResult<Dept> createDept(@RequestBody Dept f) { return ApiResult.ok(depts.save(null, f)); }

    @PutMapping("/depts/{id}")
    @PreAuthorize("hasAuthority('org:dept')")
    @Audited(action = "UPDATE", module = "ORG", targetType = "DEPT")
    public ApiResult<Dept> updateDept(@PathVariable Long id, @RequestBody Dept f) { return ApiResult.ok(depts.save(id, f)); }

    @PostMapping("/depts/{id}/status/{status}")
    @PreAuthorize("hasAuthority('org:dept')")
    @Audited(action = "SET_STATUS", module = "ORG", targetType = "DEPT")
    public ApiResult<Void> deptStatus(@PathVariable Long id, @PathVariable int status) {
        depts.setStatus(id, status == 1 ? 1 : 0);
        return ApiResult.ok();
    }

    // ---------- 人员 ----------
    @GetMapping("/staff")
    @PreAuthorize("hasAuthority('org:staff')")
    public ApiResult<PageResult<StaffVO>> staff(PageQuery q, @RequestParam(required = false) String keyword,
                                                @RequestParam(required = false) Long deptId,
                                                @RequestParam(required = false) String staffType,
                                                @RequestParam(required = false) Integer status) {
        return ApiResult.ok(staff.page(q, keyword, deptId, staffType, status));
    }

    /** 下拉选择（所有登录用户）。 */
    @GetMapping("/staff/options")
    public ApiResult<List<StaffVO>> staffOptions(@RequestParam(required = false) String staffType,
                                                 @RequestParam(required = false) Long deptId) {
        return ApiResult.ok(staff.options(staffType, deptId));
    }

    @PostMapping("/staff")
    @PreAuthorize("hasAuthority('org:staff')")
    @Audited(action = "CREATE", module = "ORG", targetType = "STAFF")
    public ApiResult<StaffVO> createStaff(@RequestBody StaffForm f) { return ApiResult.ok(staff.save(null, f)); }

    @PutMapping("/staff/{id}")
    @PreAuthorize("hasAuthority('org:staff')")
    @Audited(action = "UPDATE", module = "ORG", targetType = "STAFF")
    public ApiResult<StaffVO> updateStaff(@PathVariable Long id, @RequestBody StaffForm f) {
        return ApiResult.ok(staff.save(id, f));
    }

    public record AbxForm(String level) {}

    /** 医生个人抗菌药物处方权（为空按职称默认）。 */
    @PutMapping("/staff/{id}/abx-level")
    @PreAuthorize("hasAuthority('org:staff')")
    @Audited(action = "SET_ABX_LEVEL", module = "ORG", targetType = "STAFF")
    public ApiResult<Void> staffAbx(@PathVariable Long id, @RequestBody AbxForm f) {
        staff.setAbxLevel(id, f.level() == null || f.level().isBlank() ? null : f.level());
        return ApiResult.ok();
    }

    @PostMapping("/staff/{id}/status/{status}")
    @PreAuthorize("hasAuthority('org:staff')")
    @Audited(action = "SET_STATUS", module = "ORG", targetType = "STAFF")
    public ApiResult<Void> staffStatus(@PathVariable Long id, @PathVariable int status) {
        staff.setStatus(id, status == 1 ? 1 : 0);
        return ApiResult.ok();
    }
}

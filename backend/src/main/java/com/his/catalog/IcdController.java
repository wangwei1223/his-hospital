package com.his.catalog;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** ICD 编码库：列表与维护需要 catalog:icd(:edit)；/options 供所有登录用户检索（医生填写病案首页）。 */
@RestController
@RequestMapping("/api/catalog/icd")
public class IcdController {
    private final IcdService s;
    public IcdController(IcdService s) { this.s = s; }

    @GetMapping @PreAuthorize("hasAuthority('catalog:icd')")
    public ApiResult<PageResult<Icd>> page(PageQuery q, @RequestParam String system, @RequestParam(required = false) String version,
                                           @RequestParam(required = false) String keyword, @RequestParam(required = false) Integer status,
                                           @RequestParam(required = false) String source) {
        return ApiResult.ok(s.page(q, system, version, keyword, status, source));
    }

    @GetMapping("/versions") @PreAuthorize("hasAuthority('catalog:icd')")
    public ApiResult<List<IcdService.VersionRow>> versions(@RequestParam String system) { return ApiResult.ok(s.versions(system)); }

    @GetMapping("/options")
    public ApiResult<List<Icd>> options(@RequestParam String system, @RequestParam(required = false) String keyword,
                                        @RequestParam(required = false) String scope, @RequestParam(defaultValue = "20") int limit) {
        return ApiResult.ok(s.search(system, keyword, scope, limit));
    }

    @PostMapping @PreAuthorize("hasAuthority('catalog:icd:edit')")
    @Audited(action = "CREATE", module = "CATALOG", targetType = "ICD")
    public ApiResult<Icd> create(@RequestBody IcdService.IcdForm f) { return ApiResult.ok(s.save(null, f)); }

    @PutMapping("/{id}") @PreAuthorize("hasAuthority('catalog:icd:edit')")
    @Audited(action = "UPDATE", module = "CATALOG", targetType = "ICD")
    public ApiResult<Icd> update(@PathVariable Long id, @RequestBody IcdService.IcdForm f) { return ApiResult.ok(s.save(id, f)); }

    @PostMapping("/{id}/status/{status}") @PreAuthorize("hasAuthority('catalog:icd:edit')")
    @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "ICD")
    public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
}

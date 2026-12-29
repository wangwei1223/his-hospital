package com.his.asset;

import com.his.asset.AssetService.CardDetail;
import com.his.asset.AssetService.CardForm;
import com.his.asset.AssetService.CardPage;
import com.his.asset.AssetService.CardVO;
import com.his.asset.AssetService.CategoryForm;
import com.his.asset.AssetService.CategoryVO;
import com.his.asset.AssetService.MoveForm;
import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.org.Dept;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

/**
 * 设备资产。/api/asset/...：设备科 / 财务一侧（asset:*）；/api/material/assets...、/api/material/asset-repairs...、
 * /api/material/asset-scraps...：科室一侧（material:asset*，只看数据范围内科室的设备）。
 */
@RestController
public class AssetController {
    private static final String ANY_ASSET = "hasAuthority('asset:card') or hasAuthority('asset:repair') or hasAuthority('asset:scrap') or hasAuthority('asset:dep')";
    private final AssetService cards;
    private final RepairService repairs;
    private final ScrapService scraps;
    private final DepreciationService dep;
    private final AssetAccess access;
    private final AssetExport export;

    public AssetController(AssetService cards, RepairService repairs, ScrapService scraps, DepreciationService dep, AssetAccess access,
                           AssetExport export) {
        this.cards = cards; this.repairs = repairs; this.scraps = scraps; this.dep = dep; this.access = access; this.export = export;
    }

    public record DeptOption(Long id, String code, String name, String nameEn, String unitType) {}
    public record ReasonBody(String reason) {}
    public record RemarkBody(String remark) {}
    public record PeriodBody(String period) {}

    static DeptOption opt(Dept d) { return new DeptOption(d.getId(), d.getCode(), d.getName(), d.getNameEn(), d.getUnitType()); }

    static ResponseEntity<byte[]> xlsx(byte[] body, String fileName) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(body);
    }

    // ================================================================ 设备科：类别 / 部门

    @GetMapping("/api/asset/categories")
    @PreAuthorize(ANY_ASSET)
    public ApiResult<List<CategoryVO>> categories(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return ApiResult.ok(cards.categories(activeOnly));
    }

    @PostMapping("/api/asset/categories")
    @PreAuthorize("hasAuthority('asset:card:edit')")
    @Audited(action = "CREATE", module = "ASSET", targetType = "EQP_CATEGORY")
    public ApiResult<CategoryVO> createCategory(@RequestBody CategoryForm f) { return ApiResult.ok(cards.saveCategory(null, f)); }

    @PutMapping("/api/asset/categories/{id}")
    @PreAuthorize("hasAuthority('asset:card:edit')")
    @Audited(action = "UPDATE", module = "ASSET", targetType = "EQP_CATEGORY")
    public ApiResult<CategoryVO> updateCategory(@PathVariable Long id, @RequestBody CategoryForm f) { return ApiResult.ok(cards.saveCategory(id, f)); }

    @GetMapping("/api/asset/depts")
    @PreAuthorize(ANY_ASSET)
    public ApiResult<List<DeptOption>> depts() { return ApiResult.ok(access.allDepts().stream().map(AssetController::opt).toList()); }

    // ================================================================ 设备科：卡片

    @GetMapping("/api/asset/cards")
    @PreAuthorize("hasAuthority('asset:card')")
    public ApiResult<CardPage> cardPage(PageQuery q, @RequestParam(required = false) String keyword, @RequestParam(required = false) Long categoryId,
                                        @RequestParam(required = false) String status, @RequestParam(required = false) Long deptId,
                                        @RequestParam(required = false) String flag) {
        return ApiResult.ok(cards.page(q, keyword, categoryId, status, deptId, flag));
    }

    @GetMapping("/api/asset/cards/export")
    @PreAuthorize("hasAuthority('asset:card')")
    public ResponseEntity<byte[]> cardExport(@RequestParam(required = false) String keyword, @RequestParam(required = false) Long categoryId,
                                             @RequestParam(required = false) String status, @RequestParam(required = false) Long deptId,
                                             @RequestParam(required = false) String flag) {
        return xlsx(export.cards(cards.listAll(keyword, categoryId, status, deptId, flag)), export.cardsFile());
    }

    @GetMapping("/api/asset/cards/options")
    @PreAuthorize("hasAuthority('asset:repair:edit') or hasAuthority('asset:scrap:edit') or hasAuthority('asset:card')")
    public ApiResult<List<CardVO>> cardOptions(@RequestParam(required = false) String keyword, @RequestParam(required = false) Long deptId) {
        return ApiResult.ok(cards.options(keyword, deptId, false));
    }

    @GetMapping("/api/asset/cards/{id}")
    @PreAuthorize(ANY_ASSET)
    public ApiResult<CardDetail> card(@PathVariable Long id) { return ApiResult.ok(cards.detail(id, false)); }

    @PostMapping("/api/asset/cards")
    @PreAuthorize("hasAuthority('asset:card:edit')")
    @Audited(action = "CREATE", module = "ASSET", targetType = "EQP_ASSET")
    public ApiResult<List<CardVO>> create(@RequestBody CardForm f) { return ApiResult.ok(cards.create(f)); }

    @PutMapping("/api/asset/cards/{id}")
    @PreAuthorize("hasAuthority('asset:card:edit')")
    @Audited(action = "UPDATE", module = "ASSET", targetType = "EQP_ASSET")
    public ApiResult<CardVO> update(@PathVariable Long id, @RequestBody CardForm f) { return ApiResult.ok(cards.update(id, f)); }

    @PostMapping("/api/asset/cards/{id}/assign")
    @PreAuthorize("hasAuthority('asset:card:edit')")
    @Audited(action = "ASSIGN", module = "ASSET", targetType = "EQP_ASSET")
    public ApiResult<CardVO> assign(@PathVariable Long id, @RequestBody MoveForm f) { return ApiResult.ok(cards.assign(id, f)); }

    @PostMapping("/api/asset/cards/{id}/transfer")
    @PreAuthorize("hasAuthority('asset:card:edit')")
    @Audited(action = "TRANSFER", module = "ASSET", targetType = "EQP_ASSET")
    public ApiResult<CardVO> transfer(@PathVariable Long id, @RequestBody MoveForm f) { return ApiResult.ok(cards.transfer(id, f)); }

    @PostMapping("/api/asset/cards/{id}/return")
    @PreAuthorize("hasAuthority('asset:card:edit')")
    @Audited(action = "RETURN", module = "ASSET", targetType = "EQP_ASSET")
    public ApiResult<CardVO> returnBack(@PathVariable Long id, @RequestBody MoveForm f) { return ApiResult.ok(cards.returnBack(id, f)); }

    // ================================================================ 设备科：维修

    @GetMapping("/api/asset/repairs")
    @PreAuthorize("hasAuthority('asset:repair')")
    public ApiResult<RepairService.RepairPage> repairPage(PageQuery q, @RequestParam(required = false) String status,
                                                          @RequestParam(required = false) Long deptId, @RequestParam(required = false) String keyword,
                                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(repairs.page(q, status, deptId, keyword, from, to, null));
    }

    @GetMapping("/api/asset/repairs/{id}")
    @PreAuthorize("hasAuthority('asset:repair')")
    public ApiResult<RepairService.RepairVO> repair(@PathVariable Long id) { return ApiResult.ok(repairs.get(id, false)); }

    @PostMapping("/api/asset/repairs")
    @PreAuthorize("hasAuthority('asset:repair:edit')")
    @Audited(action = "CREATE", module = "ASSET", targetType = "EQP_REPAIR")
    public ApiResult<RepairService.RepairVO> createRepair(@RequestBody RepairService.ReportForm f) { return ApiResult.ok(repairs.report(f, false)); }

    @PostMapping("/api/asset/repairs/{id}/accept")
    @PreAuthorize("hasAuthority('asset:repair:edit')")
    @Audited(action = "ACCEPT", module = "ASSET", targetType = "EQP_REPAIR")
    public ApiResult<RepairService.RepairVO> accept(@PathVariable Long id) { return ApiResult.ok(repairs.accept(id)); }

    @PostMapping("/api/asset/repairs/{id}/finish")
    @PreAuthorize("hasAuthority('asset:repair:edit')")
    @Audited(action = "FINISH", module = "ASSET", targetType = "EQP_REPAIR")
    public ApiResult<RepairService.RepairVO> finish(@PathVariable Long id, @RequestBody RepairService.FinishForm f) {
        return ApiResult.ok(repairs.finish(id, f));
    }

    @PostMapping("/api/asset/repairs/{id}/cancel")
    @PreAuthorize("hasAuthority('asset:repair:edit')")
    @Audited(action = "CANCEL", module = "ASSET", targetType = "EQP_REPAIR")
    public ApiResult<RepairService.RepairVO> cancelRepair(@PathVariable Long id, @RequestBody ReasonBody b) {
        return ApiResult.ok(repairs.cancel(id, b.reason(), false));
    }

    // ================================================================ 设备科 / 财务：报废

    @GetMapping("/api/asset/scraps")
    @PreAuthorize("hasAuthority('asset:scrap')")
    public ApiResult<ScrapService.ScrapPage> scrapPage(PageQuery q, @RequestParam(required = false) String status,
                                                       @RequestParam(required = false) Long deptId, @RequestParam(required = false) String keyword,
                                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(scraps.page(q, status, deptId, keyword, from, to, null));
    }

    @GetMapping("/api/asset/scraps/{id}")
    @PreAuthorize("hasAuthority('asset:scrap')")
    public ApiResult<ScrapService.ScrapVO> scrap(@PathVariable Long id) { return ApiResult.ok(scraps.get(id, false)); }

    @PostMapping("/api/asset/scraps")
    @PreAuthorize("hasAuthority('asset:scrap:edit')")
    @Audited(action = "CREATE", module = "ASSET", targetType = "EQP_SCRAP")
    public ApiResult<ScrapService.ScrapVO> applyScrap(@RequestBody ScrapService.ApplyForm f) { return ApiResult.ok(scraps.apply(f, false)); }

    @PostMapping("/api/asset/scraps/{id}/approve")
    @PreAuthorize("hasAuthority('asset:scrap:review')")
    @Audited(action = "APPROVE", module = "ASSET", targetType = "EQP_SCRAP")
    public ApiResult<ScrapService.ScrapVO> approve(@PathVariable Long id, @RequestBody(required = false) RemarkBody b) {
        return ApiResult.ok(scraps.approve(id, b == null ? null : b.remark()));
    }

    @PostMapping("/api/asset/scraps/{id}/reject")
    @PreAuthorize("hasAuthority('asset:scrap:review')")
    @Audited(action = "REJECT", module = "ASSET", targetType = "EQP_SCRAP")
    public ApiResult<ScrapService.ScrapVO> reject(@PathVariable Long id, @RequestBody RemarkBody b) { return ApiResult.ok(scraps.reject(id, b.remark())); }

    @PostMapping("/api/asset/scraps/{id}/cancel")
    @PreAuthorize("hasAuthority('asset:scrap:edit')")
    @Audited(action = "CANCEL", module = "ASSET", targetType = "EQP_SCRAP")
    public ApiResult<ScrapService.ScrapVO> cancelScrap(@PathVariable Long id, @RequestBody ReasonBody b) {
        return ApiResult.ok(scraps.cancel(id, b.reason(), false));
    }

    // ================================================================ 折旧

    @GetMapping("/api/asset/dep/periods")
    @PreAuthorize("hasAuthority('asset:dep')")
    public ApiResult<List<DepreciationService.PeriodVO>> periods() { return ApiResult.ok(dep.periods()); }

    @GetMapping("/api/asset/dep/summary")
    @PreAuthorize("hasAuthority('asset:dep')")
    public ApiResult<DepreciationService.Summary> summary(@RequestParam String period) { return ApiResult.ok(dep.summary(period)); }

    @GetMapping("/api/asset/dep/details")
    @PreAuthorize("hasAuthority('asset:dep')")
    public ApiResult<com.his.common.api.PageResult<DepreciationService.DetailRow>> details(PageQuery q, @RequestParam String period,
                                                                                          @RequestParam(required = false) Long deptId,
                                                                                          @RequestParam(required = false) Long categoryId) {
        return ApiResult.ok(dep.details(q, period, deptId, categoryId));
    }

    @GetMapping("/api/asset/dep/export")
    @PreAuthorize("hasAuthority('asset:dep')")
    public ResponseEntity<byte[]> depExport(@RequestParam String period, @RequestParam(required = false) Long deptId,
                                            @RequestParam(required = false) Long categoryId) {
        return xlsx(export.deps(period, dep.detailsAll(period, deptId, categoryId)), export.depsFile(period));
    }

    @GetMapping("/api/asset/dep/logs")
    @PreAuthorize("hasAuthority('asset:dep')")
    public ApiResult<List<AssetEntities.DepLog>> depLogs(@RequestParam(required = false) String period) { return ApiResult.ok(dep.logs(period)); }

    @PostMapping("/api/asset/dep/run")
    @PreAuthorize("hasAuthority('asset:dep:run')")
    @Audited(action = "RUN", module = "ASSET", targetType = "EQP_DEP")
    public ApiResult<DepreciationService.RunResult> run(@RequestBody PeriodBody b) { return ApiResult.ok(dep.run(b.period())); }

    @PostMapping("/api/asset/dep/undo")
    @PreAuthorize("hasAuthority('asset:dep:run')")
    @Audited(action = "UNDO", module = "ASSET", targetType = "EQP_DEP")
    public ApiResult<DepreciationService.RunResult> undo(@RequestBody PeriodBody b) { return ApiResult.ok(dep.undo(b.period())); }

    // ================================================================ 科室一侧

    @GetMapping("/api/material/assets/depts")
    @PreAuthorize("hasAuthority('material:asset')")
    public ApiResult<List<DeptOption>> myDepts() { return ApiResult.ok(access.myDepts().stream().map(AssetController::opt).toList()); }

    @GetMapping("/api/material/assets")
    @PreAuthorize("hasAuthority('material:asset')")
    public ApiResult<CardPage> deptCards(PageQuery q, @RequestParam Long deptId, @RequestParam(required = false) String keyword,
                                         @RequestParam(required = false) String status) {
        return ApiResult.ok(cards.deptPage(q, deptId, keyword, status));
    }

    @GetMapping("/api/material/assets/options")
    @PreAuthorize("hasAuthority('material:asset')")
    public ApiResult<List<CardVO>> deptOptions(@RequestParam Long deptId, @RequestParam(required = false) String keyword) {
        return ApiResult.ok(cards.options(keyword, deptId, true));
    }

    @GetMapping("/api/material/assets/{id}")
    @PreAuthorize("hasAuthority('material:asset')")
    public ApiResult<CardDetail> deptCard(@PathVariable Long id) { return ApiResult.ok(cards.detail(id, true)); }

    @GetMapping("/api/material/asset-repairs")
    @PreAuthorize("hasAuthority('material:asset')")
    public ApiResult<RepairService.RepairPage> deptRepairs(PageQuery q, @RequestParam(required = false) Long deptId,
                                                           @RequestParam(required = false) String status, @RequestParam(required = false) String keyword) {
        if (deptId != null) access.requireMine(deptId);
        return ApiResult.ok(repairs.page(q, status, deptId, keyword, null, null, access.scopeOrNull()));
    }

    @PostMapping("/api/material/asset-repairs")
    @PreAuthorize("hasAuthority('material:asset:edit')")
    @Audited(action = "CREATE", module = "ASSET", targetType = "EQP_REPAIR")
    public ApiResult<RepairService.RepairVO> deptReport(@RequestBody RepairService.ReportForm f) { return ApiResult.ok(repairs.report(f, true)); }

    @PostMapping("/api/material/asset-repairs/{id}/cancel")
    @PreAuthorize("hasAuthority('material:asset:edit')")
    @Audited(action = "CANCEL", module = "ASSET", targetType = "EQP_REPAIR")
    public ApiResult<RepairService.RepairVO> deptCancelRepair(@PathVariable Long id, @RequestBody ReasonBody b) {
        return ApiResult.ok(repairs.cancel(id, b.reason(), true));
    }

    @GetMapping("/api/material/asset-scraps")
    @PreAuthorize("hasAuthority('material:asset')")
    public ApiResult<ScrapService.ScrapPage> deptScraps(PageQuery q, @RequestParam(required = false) Long deptId,
                                                        @RequestParam(required = false) String status, @RequestParam(required = false) String keyword) {
        if (deptId != null) access.requireMine(deptId);
        return ApiResult.ok(scraps.page(q, status, deptId, keyword, null, null, access.scopeOrNull()));
    }

    @PostMapping("/api/material/asset-scraps")
    @PreAuthorize("hasAuthority('material:asset:edit')")
    @Audited(action = "CREATE", module = "ASSET", targetType = "EQP_SCRAP")
    public ApiResult<ScrapService.ScrapVO> deptApplyScrap(@RequestBody ScrapService.ApplyForm f) { return ApiResult.ok(scraps.apply(f, true)); }

    @PostMapping("/api/material/asset-scraps/{id}/cancel")
    @PreAuthorize("hasAuthority('material:asset:edit')")
    @Audited(action = "CANCEL", module = "ASSET", targetType = "EQP_SCRAP")
    public ApiResult<ScrapService.ScrapVO> deptCancelScrap(@PathVariable Long id, @RequestBody ReasonBody b) {
        return ApiResult.ok(scraps.cancel(id, b.reason(), true));
    }
}

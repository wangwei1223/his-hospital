package com.his.catalog;

import com.his.audit.Audited;
import com.his.catalog.CatalogServices.*;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 医疗字典接口。列表与维护需要对应字典权限；/options 供所有登录用户检索（开立医嘱、选择诊断等）。
 */
public final class CatalogControllers {
    private CatalogControllers() {}

    private static boolean has(String s) { return s != null && !s.isBlank(); }

    /** 为药品、耗材、收费项目列表附加当前价格。 */
    private static <T extends CatalogEntity> PageResult<T> withPrices(PageResult<T> page, PriceService prices, String type,
                                                                        java.util.function.BiConsumer<T, BigDecimal> setter) {
        Map<String, Price> m = prices.pricesAt(type, page.records().stream().map(CatalogEntity::getCode).toList(), LocalDateTime.now());
        page.records().forEach(r -> { Price p = m.get(r.getCode()); setter.accept(r, p == null ? null : p.getUnitPrice()); });
        return page;
    }

    static final List<String> DIAG_SYSTEMS = List.of("ICD10-CN", "WHO-ICD10", "ICD10-NHSA");
    static final List<String> PROC_SYSTEMS = List.of("ICD9CM3-CN", "ICD9CM", "ICD9CM3-NHSA");

    private static <T extends CatalogEntity> List<T> withCodes(List<T> rows, CodeMapService maps, String type, List<String> systems,
                                                               java.util.function.BiConsumer<T, CodeMap> setter) {
        Map<String, CodeMap> m = maps.defaults(type, rows.stream().map(CatalogEntity::getCode).toList(), systems);
        rows.forEach(r -> { CodeMap c = m.get(r.getCode()); if (c != null) setter.accept(r, c); });
        return rows;
    }

    // ---------------- 诊断 ----------------
    @RestController
    @RequestMapping("/api/catalog/diagnoses")
    public static class DiagnosisController {
        private final DiagnosisService s;
        private final CodeMapService maps;
        public DiagnosisController(DiagnosisService s, CodeMapService maps) { this.s = s; this.maps = maps; }
        private List<Diagnosis> codes(List<Diagnosis> rows) {
            return withCodes(rows, maps, "DIAGNOSIS", DIAG_SYSTEMS, (r, c) -> { r.setExternalCode(c.getExternalCode()); r.setExternalSystem(c.getCodeSystem()); });
        }

        @GetMapping @PreAuthorize("hasAuthority('catalog:diagnosis')")
        public ApiResult<PageResult<Diagnosis>> page(PageQuery q, @RequestParam(required = false) String keyword,
                                                     @RequestParam(required = false) Integer status,
                                                     @RequestParam(required = false) String category,
                                                     @RequestParam(required = false) String specialty) {
            var page = s.page(q, keyword, status, w -> w.eq(has(category), "category", category).eq(has(specialty), "specialty", specialty));
            codes(page.records());
            return ApiResult.ok(page);
        }
        @GetMapping("/options")
        public ApiResult<List<Diagnosis>> options(@RequestParam(required = false) String keyword, @RequestParam(defaultValue = "20") int limit,
                                                  @RequestParam(required = false) String category) {
            return ApiResult.ok(codes(s.options(keyword, limit, w -> w.eq(has(category), "category", category))));
        }
        @GetMapping("/{id}") @PreAuthorize("hasAuthority('catalog:diagnosis')")
        public ApiResult<Diagnosis> get(@PathVariable Long id) { return ApiResult.ok(s.get(id)); }
        @PostMapping @PreAuthorize("hasAuthority('catalog:diagnosis:edit')")
        @Audited(action = "CREATE", module = "CATALOG", targetType = "DIAGNOSIS")
        public ApiResult<Diagnosis> create(@RequestBody Diagnosis f) { return ApiResult.ok(s.create(f)); }
        @PutMapping("/{id}") @PreAuthorize("hasAuthority('catalog:diagnosis:edit')")
        @Audited(action = "UPDATE", module = "CATALOG", targetType = "DIAGNOSIS")
        public ApiResult<Diagnosis> update(@PathVariable Long id, @RequestBody Diagnosis f) { return ApiResult.ok(s.update(id, f)); }
        @PostMapping("/{id}/status/{status}") @PreAuthorize("hasAuthority('catalog:diagnosis:edit')")
        @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "DIAGNOSIS")
        public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
    }

    // ---------------- 手术操作 ----------------
    @RestController
    @RequestMapping("/api/catalog/procedures")
    public static class ProcedureController {
        private final ProcedureService s;
        private final CodeMapService maps;
        public ProcedureController(ProcedureService s, CodeMapService maps) { this.s = s; this.maps = maps; }
        private List<Procedure> codes(List<Procedure> rows) {
            return withCodes(rows, maps, "PROCEDURE", PROC_SYSTEMS, (r, c) -> { r.setExternalCode(c.getExternalCode()); r.setExternalSystem(c.getCodeSystem()); });
        }

        @GetMapping @PreAuthorize("hasAuthority('catalog:procedure')")
        public ApiResult<PageResult<Procedure>> page(PageQuery q, @RequestParam(required = false) String keyword,
                                                     @RequestParam(required = false) Integer status,
                                                     @RequestParam(required = false) String opType) {
            var page = s.page(q, keyword, status, w -> w.eq(has(opType), "op_type", opType));
            codes(page.records());
            return ApiResult.ok(page);
        }
        @GetMapping("/options")
        public ApiResult<List<Procedure>> options(@RequestParam(required = false) String keyword, @RequestParam(defaultValue = "20") int limit) {
            return ApiResult.ok(codes(s.options(keyword, limit, null)));
        }
        @GetMapping("/{id}") @PreAuthorize("hasAuthority('catalog:procedure')")
        public ApiResult<Procedure> get(@PathVariable Long id) { return ApiResult.ok(s.get(id)); }
        @PostMapping @PreAuthorize("hasAuthority('catalog:procedure:edit')")
        @Audited(action = "CREATE", module = "CATALOG", targetType = "PROCEDURE")
        public ApiResult<Procedure> create(@RequestBody Procedure f) { return ApiResult.ok(s.create(f)); }
        @PutMapping("/{id}") @PreAuthorize("hasAuthority('catalog:procedure:edit')")
        @Audited(action = "UPDATE", module = "CATALOG", targetType = "PROCEDURE")
        public ApiResult<Procedure> update(@PathVariable Long id, @RequestBody Procedure f) { return ApiResult.ok(s.update(id, f)); }
        @PostMapping("/{id}/status/{status}") @PreAuthorize("hasAuthority('catalog:procedure:edit')")
        @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "PROCEDURE")
        public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
    }

    // ---------------- 收费项目 ----------------
    @RestController
    @RequestMapping("/api/catalog/charges")
    public static class ChargeItemController {
        private final ChargeItemService s;
        private final PriceService prices;
        public ChargeItemController(ChargeItemService s, PriceService prices) { this.s = s; this.prices = prices; }

        @GetMapping @PreAuthorize("hasAuthority('catalog:charge')")
        public ApiResult<PageResult<ChargeItem>> page(PageQuery q, @RequestParam(required = false) String keyword,
                                                      @RequestParam(required = false) Integer status,
                                                      @RequestParam(required = false) String feeCategory) {
            return ApiResult.ok(withPrices(s.page(q, keyword, status, w -> w.eq(has(feeCategory), "fee_category", feeCategory)),
                    prices, "CHARGE", ChargeItem::setCurrentPrice));
        }
        @GetMapping("/options")
        public ApiResult<List<ChargeItem>> options(@RequestParam(required = false) String keyword, @RequestParam(defaultValue = "20") int limit) {
            return ApiResult.ok(s.options(keyword, limit, null));
        }
        @GetMapping("/{id}") @PreAuthorize("hasAuthority('catalog:charge')")
        public ApiResult<ChargeItem> get(@PathVariable Long id) { return ApiResult.ok(s.get(id)); }
        @PostMapping @PreAuthorize("hasAuthority('catalog:charge:edit')")
        @Audited(action = "CREATE", module = "CATALOG", targetType = "CHARGE_ITEM")
        public ApiResult<ChargeItem> create(@RequestBody ChargeItem f) { return ApiResult.ok(s.create(f)); }
        @PutMapping("/{id}") @PreAuthorize("hasAuthority('catalog:charge:edit')")
        @Audited(action = "UPDATE", module = "CATALOG", targetType = "CHARGE_ITEM")
        public ApiResult<ChargeItem> update(@PathVariable Long id, @RequestBody ChargeItem f) { return ApiResult.ok(s.update(id, f)); }
        @PostMapping("/{id}/status/{status}") @PreAuthorize("hasAuthority('catalog:charge:edit')")
        @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "CHARGE_ITEM")
        public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
    }

    // ---------------- 诊疗项目 ----------------
    @RestController
    @RequestMapping("/api/catalog/items")
    public static class ClinicalItemController {
        private final ClinicalItemService s;
        private final ItemChargeService charges;
        public ClinicalItemController(ClinicalItemService s, ItemChargeService charges) { this.s = s; this.charges = charges; }

        private PageResult<ClinicalItem> withTotals(PageResult<ClinicalItem> page) {
            List<String> codes = page.records().stream().map(CatalogEntity::getCode).toList();
            Map<String, BigDecimal> totals = charges.currentTotals(codes);
            Map<String, Long> counts = charges.lineCounts(codes);
            page.records().forEach(r -> {
                r.setCurrentPrice(totals.get(r.getCode()));
                r.setChargeLines(counts.getOrDefault(r.getCode(), 0L).intValue());
            });
            return page;
        }

        @GetMapping @PreAuthorize("hasAuthority('catalog:item')")
        public ApiResult<PageResult<ClinicalItem>> page(PageQuery q, @RequestParam(required = false) String keyword,
                                                        @RequestParam(required = false) Integer status,
                                                        @RequestParam(required = false) String category,
                                                        @RequestParam(required = false) String requestType,
                                                        @RequestParam(required = false) Long execDeptId) {
            return ApiResult.ok(withTotals(s.page(q, keyword, status, w -> w.eq(has(category), "category", category)
                    .eq(has(requestType), "request_type", requestType).eq(execDeptId != null, "exec_dept_id", execDeptId))));
        }
        @GetMapping("/options")
        public ApiResult<List<ClinicalItem>> options(@RequestParam(required = false) String keyword, @RequestParam(defaultValue = "20") int limit,
                                                     @RequestParam(required = false) String requestType) {
            return ApiResult.ok(s.options(keyword, limit, w -> w.eq(has(requestType), "request_type", requestType)));
        }
        @GetMapping("/{id}") @PreAuthorize("hasAuthority('catalog:item')")
        public ApiResult<ClinicalItem> get(@PathVariable Long id) { return ApiResult.ok(s.get(id)); }
        @GetMapping("/{id}/charges") @PreAuthorize("hasAuthority('catalog:item')")
        public ApiResult<List<ItemChargeService.ChargeLineVO>> chargeLines(@PathVariable Long id) {
            return ApiResult.ok(charges.detail(s.get(id).getCode()));
        }
        @PutMapping("/{id}/charges") @PreAuthorize("hasAuthority('catalog:item:edit')")
        @Audited(action = "SET_CHARGES", module = "CATALOG", targetType = "CLINICAL_ITEM")
        public ApiResult<Void> setCharges(@PathVariable Long id, @RequestBody List<ItemChargeService.ChargeLine> lines) {
            charges.replace(id, lines);
            return ApiResult.ok();
        }
        @PostMapping @PreAuthorize("hasAuthority('catalog:item:edit')")
        @Audited(action = "CREATE", module = "CATALOG", targetType = "CLINICAL_ITEM")
        public ApiResult<ClinicalItem> create(@RequestBody ClinicalItem f) { return ApiResult.ok(s.create(f)); }
        @PutMapping("/{id}") @PreAuthorize("hasAuthority('catalog:item:edit')")
        @Audited(action = "UPDATE", module = "CATALOG", targetType = "CLINICAL_ITEM")
        public ApiResult<ClinicalItem> update(@PathVariable Long id, @RequestBody ClinicalItem f) { return ApiResult.ok(s.update(id, f)); }
        @PostMapping("/{id}/status/{status}") @PreAuthorize("hasAuthority('catalog:item:edit')")
        @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "CLINICAL_ITEM")
        public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
    }

    // ---------------- 药品 ----------------
    @RestController
    @RequestMapping("/api/catalog/drugs")
    public static class DrugController {
        private final DrugService s;
        private final PriceService prices;
        public DrugController(DrugService s, PriceService prices) { this.s = s; this.prices = prices; }

        @GetMapping @PreAuthorize("hasAuthority('catalog:drug')")
        public ApiResult<PageResult<Drug>> page(PageQuery q, @RequestParam(required = false) String keyword,
                                                @RequestParam(required = false) Integer status,
                                                @RequestParam(required = false) String drugCategory,
                                                @RequestParam(required = false) String antibacterialLevel) {
            return ApiResult.ok(withPrices(s.page(q, keyword, status, w -> w.eq(has(drugCategory), "drug_category", drugCategory)
                    .eq(has(antibacterialLevel), "antibacterial_level", antibacterialLevel)), prices, "DRUG", Drug::setCurrentPrice));
        }
        @GetMapping("/options")
        public ApiResult<List<Drug>> options(@RequestParam(required = false) String keyword, @RequestParam(defaultValue = "20") int limit,
                                             @RequestParam(required = false) String drugCategory) {
            return ApiResult.ok(s.options(keyword, limit, w -> w.eq(has(drugCategory), "drug_category", drugCategory)));
        }
        @GetMapping("/{id}") @PreAuthorize("hasAuthority('catalog:drug')")
        public ApiResult<Drug> get(@PathVariable Long id) { return ApiResult.ok(s.get(id)); }
        @PostMapping @PreAuthorize("hasAuthority('catalog:drug:edit')")
        @Audited(action = "CREATE", module = "CATALOG", targetType = "DRUG")
        public ApiResult<Drug> create(@RequestBody Drug f) { return ApiResult.ok(s.create(f)); }
        @PutMapping("/{id}") @PreAuthorize("hasAuthority('catalog:drug:edit')")
        @Audited(action = "UPDATE", module = "CATALOG", targetType = "DRUG")
        public ApiResult<Drug> update(@PathVariable Long id, @RequestBody Drug f) { return ApiResult.ok(s.update(id, f)); }
        @PostMapping("/{id}/status/{status}") @PreAuthorize("hasAuthority('catalog:drug:edit')")
        @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "DRUG")
        public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
    }

    // ---------------- 耗材 ----------------
    @RestController
    @RequestMapping("/api/catalog/materials")
    public static class MaterialController {
        private final MaterialService s;
        private final PriceService prices;
        public MaterialController(MaterialService s, PriceService prices) { this.s = s; this.prices = prices; }

        @GetMapping @PreAuthorize("hasAuthority('catalog:material')")
        public ApiResult<PageResult<Material>> page(PageQuery q, @RequestParam(required = false) String keyword,
                                                    @RequestParam(required = false) Integer status) {
            return ApiResult.ok(withPrices(s.page(q, keyword, status, null), prices, "MATERIAL", Material::setCurrentPrice));
        }
        @GetMapping("/options")
        public ApiResult<List<Material>> options(@RequestParam(required = false) String keyword, @RequestParam(defaultValue = "20") int limit) {
            return ApiResult.ok(s.options(keyword, limit, null));
        }
        @GetMapping("/{id}") @PreAuthorize("hasAuthority('catalog:material')")
        public ApiResult<Material> get(@PathVariable Long id) { return ApiResult.ok(s.get(id)); }
        @PostMapping @PreAuthorize("hasAuthority('catalog:material:edit')")
        @Audited(action = "CREATE", module = "CATALOG", targetType = "MATERIAL")
        public ApiResult<Material> create(@RequestBody Material f) { return ApiResult.ok(s.create(f)); }
        @PutMapping("/{id}") @PreAuthorize("hasAuthority('catalog:material:edit')")
        @Audited(action = "UPDATE", module = "CATALOG", targetType = "MATERIAL")
        public ApiResult<Material> update(@PathVariable Long id, @RequestBody Material f) { return ApiResult.ok(s.update(id, f)); }
        @PostMapping("/{id}/status/{status}") @PreAuthorize("hasAuthority('catalog:material:edit')")
        @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "MATERIAL")
        public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
    }

    // ---------------- 频次 ----------------
    @RestController
    @RequestMapping("/api/catalog/frequencies")
    public static class FrequencyController {
        private final FrequencyService s;
        public FrequencyController(FrequencyService s) { this.s = s; }

        @GetMapping @PreAuthorize("hasAuthority('catalog:frequency')")
        public ApiResult<PageResult<Frequency>> page(PageQuery q, @RequestParam(required = false) String keyword,
                                                     @RequestParam(required = false) Integer status) {
            return ApiResult.ok(s.page(q, keyword, status, null));
        }
        @GetMapping("/options")
        public ApiResult<List<Frequency>> options() { return ApiResult.ok(s.options(null, 100, null)); }
        @PostMapping @PreAuthorize("hasAuthority('catalog:frequency:edit')")
        @Audited(action = "CREATE", module = "CATALOG", targetType = "FREQUENCY")
        public ApiResult<Frequency> create(@RequestBody Frequency f) { return ApiResult.ok(s.create(f)); }
        @PutMapping("/{id}") @PreAuthorize("hasAuthority('catalog:frequency:edit')")
        @Audited(action = "UPDATE", module = "CATALOG", targetType = "FREQUENCY")
        public ApiResult<Frequency> update(@PathVariable Long id, @RequestBody Frequency f) { return ApiResult.ok(s.update(id, f)); }
        @PostMapping("/{id}/status/{status}") @PreAuthorize("hasAuthority('catalog:frequency:edit')")
        @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "FREQUENCY")
        public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
    }

    // ---------------- 编码映射 ----------------
    @RestController
    @RequestMapping("/api/catalog/mappings")
    public static class CodeMapController {
        private final CodeMapService s;
        public CodeMapController(CodeMapService s) { this.s = s; }

        @GetMapping @PreAuthorize("hasAuthority('catalog')")
        public ApiResult<List<CodeMap>> list(@RequestParam String entityType, @RequestParam String internalCode) {
            return ApiResult.ok(s.list(entityType, internalCode));
        }
        @PostMapping @PreAuthorize("hasAuthority('catalog:mapping:edit')")
        @Audited(action = "CREATE", module = "CATALOG", targetType = "CODE_MAP")
        public ApiResult<CodeMap> create(@RequestBody CodeMap f) { return ApiResult.ok(s.save(null, f)); }
        @PutMapping("/{id}") @PreAuthorize("hasAuthority('catalog:mapping:edit')")
        @Audited(action = "UPDATE", module = "CATALOG", targetType = "CODE_MAP")
        public ApiResult<CodeMap> update(@PathVariable Long id, @RequestBody CodeMap f) { return ApiResult.ok(s.save(id, f)); }
        @PostMapping("/{id}/status/{status}") @PreAuthorize("hasAuthority('catalog:mapping:edit')")
        @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "CODE_MAP")
        public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
    }

    // ---------------- 价格 ----------------
    @RestController
    @RequestMapping("/api/catalog/prices")
    public static class PriceController {
        private final PriceService s;
        public PriceController(PriceService s) { this.s = s; }

        public record ReviewForm(String comment) {}

        /** 价目表：项目 + 当前价 + 未来价。 */
        @GetMapping("/list") @PreAuthorize("hasAuthority('catalog:price')")
        public ApiResult<PageResult<PriceService.PriceListRow>> priceList(PageQuery q, @RequestParam String itemType,
                                                                          @RequestParam(required = false) String keyword) {
            return ApiResult.ok(s.priceList(q, itemType, keyword));
        }
        /** 调价记录（如待审批）。 */
        @GetMapping @PreAuthorize("hasAuthority('catalog:price')")
        public ApiResult<PageResult<PriceService.PriceVO>> page(PageQuery q, @RequestParam(required = false) String status,
                                                                @RequestParam(required = false) String itemType) {
            return ApiResult.ok(s.page(q, status, itemType));
        }
        @GetMapping("/history") @PreAuthorize("hasAuthority('catalog:price')")
        public ApiResult<List<PriceService.PriceVO>> history(@RequestParam String itemType, @RequestParam String itemCode) {
            return ApiResult.ok(s.history(itemType, itemCode));
        }
        /** 试算：指定时刻、数量的应收金额（验证拆零与价格时段）。 */
        @GetMapping("/quote") @PreAuthorize("hasAuthority('catalog:price')")
        public ApiResult<PriceService.Quote> quote(@RequestParam String itemType, @RequestParam String itemCode,
                                                   @RequestParam BigDecimal qty,
                                                   @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME) LocalDateTime at) {
            return ApiResult.ok(s.quote(itemType, itemCode, qty, at));
        }
        @PostMapping @PreAuthorize("hasAuthority('catalog:price:edit')")
        @Audited(action = "SUBMIT", module = "CATALOG", targetType = "PRICE")
        public ApiResult<PriceService.PriceVO> submit(@RequestBody PriceService.SubmitForm f) { return ApiResult.ok(s.submit(f)); }
        @PostMapping("/{id}/withdraw") @PreAuthorize("hasAuthority('catalog:price:edit')")
        @Audited(action = "WITHDRAW", module = "CATALOG", targetType = "PRICE")
        public ApiResult<Void> withdraw(@PathVariable Long id) { s.withdraw(id); return ApiResult.ok(); }
        @PostMapping("/{id}/approve") @PreAuthorize("hasAuthority('catalog:price:approve')")
        @Audited(action = "APPROVE", module = "CATALOG", targetType = "PRICE")
        public ApiResult<Void> approve(@PathVariable Long id, @RequestBody(required = false) ReviewForm f) {
            s.approve(id, f == null ? null : f.comment());
            return ApiResult.ok();
        }
        public record BatchReviewForm(java.util.List<Long> ids, String comment) {}
        @PostMapping("/approve-batch") @PreAuthorize("hasAuthority('catalog:price:approve')")
        @Audited(action = "APPROVE_BATCH", module = "CATALOG", targetType = "PRICE")
        public ApiResult<Integer> approveBatch(@RequestBody BatchReviewForm f) { return ApiResult.ok(s.approveBatch(f.ids(), f.comment())); }
        @PostMapping("/{id}/reject") @PreAuthorize("hasAuthority('catalog:price:approve')")
        @Audited(action = "REJECT", module = "CATALOG", targetType = "PRICE")
        public ApiResult<Void> reject(@PathVariable Long id, @RequestBody ReviewForm f) { s.reject(id, f.comment()); return ApiResult.ok(); }
        @PostMapping("/{id}/revoke") @PreAuthorize("hasAuthority('catalog:price:approve')")
        @Audited(action = "REVOKE", module = "CATALOG", targetType = "PRICE")
        public ApiResult<Void> revoke(@PathVariable Long id, @RequestBody ReviewForm f) { s.revoke(id, f.comment()); return ApiResult.ok(); }
    }
}

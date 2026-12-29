package com.his.dict;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/dicts")
public class DictController {
    private final DictService service;
    public DictController(DictService service) { this.service = service; }

    /** 所有登录用户：批量获取启用的值域，例如 ?types=GENDER,ID_TYPE */
    @GetMapping("/items")
    public ApiResult<Map<String, List<DictItem>>> batch(@RequestParam String types) {
        return ApiResult.ok(service.batch(Arrays.stream(types.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList()));
    }

    @GetMapping("/types")
    @PreAuthorize("hasAuthority('system:dict')")
    public ApiResult<List<DictType>> types() { return ApiResult.ok(service.types()); }

    @GetMapping("/types/{type}/items")
    @PreAuthorize("hasAuthority('system:dict')")
    public ApiResult<List<DictItem>> items(@PathVariable String type) { return ApiResult.ok(service.items(type, false)); }

    @PostMapping("/types/{type}/items")
    @PreAuthorize("hasAuthority('system:dict')")
    @Audited(action = "CREATE", module = "DICT", targetType = "DICT_ITEM")
    public ApiResult<DictItem> create(@PathVariable String type, @RequestBody DictItem f) {
        return ApiResult.ok(service.create(type, f));
    }

    @PutMapping("/items/{id}")
    @PreAuthorize("hasAuthority('system:dict')")
    @Audited(action = "UPDATE", module = "DICT", targetType = "DICT_ITEM")
    public ApiResult<Void> update(@PathVariable Long id, @RequestBody DictItem f) {
        service.update(id, f);
        return ApiResult.ok();
    }
}

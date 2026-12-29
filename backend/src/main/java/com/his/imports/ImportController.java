package com.his.imports;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 批量导入。每种类型的权限在 ImportService 中按类型校验（与界面维护同一权限）。 */
@RestController
@RequestMapping("/api/import")
public class ImportController {
    private final ImportService s;

    public ImportController(ImportService s) { this.s = s; }

    @GetMapping("/types")
    public ApiResult<List<ImportService.TypeVO>> types(@RequestParam(required = false) String group) {
        return ApiResult.ok(s.types(group));
    }

    @GetMapping("/{type}/template")
    public ResponseEntity<byte[]> template(@PathVariable String type) {
        byte[] body = s.template(type);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(s.fileName(type), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(body);
    }

    /** 校验：不写入任何数据。 */
    @PostMapping("/{type}/validate")
    @Audited(action = "IMPORT_VALIDATE", module = "IMPORT", targetType = "IMPORT")
    public ApiResult<ImportService.Result> validate(@PathVariable String type, @RequestParam("file") MultipartFile file) throws IOException {
        return ApiResult.ok(s.run(type, file.getOriginalFilename(), file.getBytes(), false));
    }

    /** 导入：重新校验，全部通过才提交。 */
    @PostMapping("/{type}/commit")
    @Audited(action = "IMPORT", module = "IMPORT", targetType = "IMPORT")
    public ApiResult<ImportService.Result> commit(@PathVariable String type, @RequestParam("file") MultipartFile file) throws IOException {
        return ApiResult.ok(s.run(type, file.getOriginalFilename(), file.getBytes(), true));
    }

    @GetMapping("/batches")
    public ApiResult<PageResult<ImportService.BatchVO>> batches(PageQuery q, @RequestParam(required = false) String group) {
        return ApiResult.ok(s.batches(q, group));
    }
}

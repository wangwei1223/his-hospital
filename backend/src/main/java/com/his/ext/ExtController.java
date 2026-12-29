package com.his.ext;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.sim.SimSettings;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

/** 接口管理：各外部系统的模式与今日调用统计、接口日志、模拟参数。 */
@RestController
@RequestMapping("/api/ext")
@PreAuthorize("hasAuthority('system:integration')")
public class ExtController {
    private static final List<ExtSystem> ACTIVE = List.of(ExtSystem.values());

    private final ExtProperties props;
    private final ExtCallLogService logs;
    private final SimSettings settings;

    public ExtController(ExtProperties props, ExtCallLogService logs, SimSettings settings) {
        this.props = props; this.logs = logs; this.settings = settings;
    }

    public record SystemVO(String code, String mode, long todayTotal, long todayFailed, long avgMs) {}

    @GetMapping("/overview")
    public ApiResult<List<SystemVO>> overview() {
        Map<String, ExtCallLogService.Stat> stats = new HashMap<>();
        logs.todayStats().forEach(s -> stats.put(s.systemCode(), s));
        List<SystemVO> out = new ArrayList<>();
        for (ExtSystem s : ACTIVE) {
            var st = stats.get(s.name());
            out.add(new SystemVO(s.name(), props.isSim(s) ? "SIM" : "REAL", st == null ? 0 : st.total(), st == null ? 0 : st.failed(),
                    st == null ? 0 : st.avgMs()));
        }
        return ApiResult.ok(out);
    }

    @GetMapping("/logs")
    public ApiResult<PageResult<ExtCallLogService.LogRow>> logs(PageQuery q, @RequestParam(required = false) String system,
            @RequestParam(required = false) String interfaceCode, @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(logs.page(q, system, interfaceCode, success, keyword, from, to));
    }

    @GetMapping("/logs/{id}")
    public ApiResult<ExtCallLog> log(@PathVariable Long id) { return ApiResult.ok(logs.get(id)); }

    public record SettingVO(String key, String type, String value, String defaultValue, String labelZh, String labelEn) {}

    private static ExtSystem system(String code) {
        try {
            ExtSystem s = ExtSystem.valueOf(code);
            if (ACTIVE.contains(s)) return s;
        } catch (IllegalArgumentException ignored) { /* fall through */ }
        throw new BizException("error.validation", "system");
    }

    @GetMapping("/settings/{system}")
    public ApiResult<List<SettingVO>> settings(@PathVariable String system) {
        ExtSystem s = system(system);
        Map<String, String> v = settings.values(s);
        return ApiResult.ok(settings.defs(s).stream()
                .map(d -> new SettingVO(d.key(), d.type(), v.get(d.key()), d.defaultValue(), d.zh(), d.en())).toList());
    }

    @PutMapping("/settings/{system}")
    @Audited(action = "UPDATE", module = "INTEGRATION", targetType = "SIM_SETTING")
    public ApiResult<Void> saveSettings(@PathVariable String system, @RequestBody Map<String, String> values) {
        ExtSystem s = system(system);
        settings.setAll(s, values);
        return ApiResult.ok();
    }
}

package com.his.system.service;

import com.his.common.exception.BizException;
import com.his.security.CurrentUser;
import com.his.system.entity.Param;
import com.his.system.mapper.ParamMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 系统参数，内存缓存，修改后立即生效。 */
@Service
public class ParamService {
    public static final String SECURITY = "SECURITY";
    private final ParamMapper mapper;
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public ParamService(ParamMapper mapper) { this.mapper = mapper; }

    public String get(String key, String def) {
        String v = cache.computeIfAbsent(key, k -> {
            Param p = mapper.selectById(k);
            return p == null ? "\u0000" : p.getParamValue();
        });
        return "\u0000".equals(v) ? def : v;
    }

    public int getInt(String key, int def) {
        try { return Integer.parseInt(get(key, String.valueOf(def))); } catch (NumberFormatException e) { return def; }
    }

    public boolean getBool(String key, boolean def) { return Boolean.parseBoolean(get(key, String.valueOf(def))); }

    /** @param category 参数分类，可用逗号分隔多个（如 SYSTEM,STORE,OPS）；为空返回全部。 */
    public List<Param> list(String category) {
        java.util.Set<String> cats = category == null || category.isBlank() ? null
                : java.util.Arrays.stream(category.split(",")).map(String::trim).collect(java.util.stream.Collectors.toSet());
        return mapper.selectList(null).stream()
                .filter(p -> cats == null || cats.contains(p.getCategory()))
                .sorted(Comparator.comparing(Param::getParamKey)).toList();
    }

    public Param find(String key) {
        Param p = mapper.selectById(key);
        if (p == null) throw BizException.notFound(key);
        return p;
    }

    public void update(String key, String value) {
        Param p = find(key);
        String v = value == null ? "" : value.trim();
        switch (p.getValueType()) {
            case "INT" -> {
                try { if (Integer.parseInt(v) < 0) throw new NumberFormatException(); }
                catch (NumberFormatException e) { throw new BizException("param.invalidInt", p.getName()); }
            }
            case "BOOL" -> {
                if (!v.equals("true") && !v.equals("false")) throw new BizException("param.invalidBool", p.getName());
            }
            default -> { }
        }
        p.setParamValue(v);
        p.setUpdatedBy(CurrentUser.idOrNull());
        p.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(p);
        cache.remove(key);
    }
}

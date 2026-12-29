package com.his.catalog;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.util.Pinyin;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * ICD 编码库（病案首页编码用）。
 * <ul>
 *   <li>疾病诊断 ICD10-CN、手术操作 ICD9CM3-CN，按版本存放，当前版本由参数 emr.icdDiagVersion / emr.icdOpVersion 决定</li>
 *   <li>检索只查当前版本中启用的条目；疾病编码库中的形态学编码（如 M8140/3）只在病理诊断中检索</li>
 * </ul>
 */
@Service
public class IcdService {
    public static final Set<String> SYSTEMS = Set.of(Icd.DIAG, Icd.OP);
    /** 检索范围：DIAG 疾病（不含形态学）/ EXTERNAL 损伤中毒外部原因（V01-Y98）/ MORPH 肿瘤形态学 */
    public static final Set<String> SCOPES = Set.of("DIAG", "EXTERNAL", "MORPH");
    static final Set<String> OP_TYPES = Set.of("SURGERY", "PROCEDURE", "DIAGNOSTIC", "INTERVENTION");

    private final CatalogMappers.IcdMapper mapper;
    private final ParamService params;

    public IcdService(CatalogMappers.IcdMapper mapper, ParamService params) { this.mapper = mapper; this.params = params; }

    public record IcdForm(String codeSystem, String codeVersion, String code, String name, String genderLimit, String opType, Integer opLevel) {}
    public record VersionRow(String codeSystem, String codeVersion, int total, int active, boolean current) {}

    public String currentVersion(String system) {
        return Icd.OP.equals(system) ? params.get("emr.icdOpVersion", "3.0") : params.get("emr.icdDiagVersion", "2.0");
    }

    private static void system(String s) { if (!SYSTEMS.contains(s)) throw new BizException("error.validation", "codeSystem"); }

    public PageResult<Icd> page(PageQuery q, String system, String version, String keyword, Integer status, String source) {
        system(system);
        String v = version == null || version.isBlank() ? currentVersion(system) : version.trim();
        LambdaQueryWrapper<Icd> w = new LambdaQueryWrapper<Icd>().eq(Icd::getCodeSystem, system).eq(Icd::getCodeVersion, v)
                .eq(status != null, Icd::getStatus, status).eq(source != null && !source.isBlank(), Icd::getSource, source);
        keyword(w, keyword);
        return PageResult.of(mapper.selectPage(q.toPage(), w.orderByAsc(Icd::getCode)));
    }

    private static void keyword(LambdaQueryWrapper<Icd> w, String keyword) {
        if (keyword == null || keyword.isBlank()) return;
        String k = keyword.trim();
        w.and(x -> x.likeRight(Icd::getCode, k).or().likeRight(Icd::getCode, k.toUpperCase()).or().like(Icd::getName, k)
                .or().likeRight(Icd::getPinyin, k.toUpperCase()));
    }

    /** 各版本条目数（编码库页面切换版本用）。 */
    public List<VersionRow> versions(String system) {
        system(system);
        String cur = currentVersion(system);
        Map<String, long[]> m = new TreeMap<>();
        for (Map<String, Object> r : mapper.selectMaps(new QueryWrapper<Icd>().select("code_version", "status", "count(*) AS n")
                .eq("code_system", system).groupBy("code_version", "status"))) {
            long[] c = m.computeIfAbsent(String.valueOf(val(r, "code_version")), k -> new long[2]);
            long n = ((Number) val(r, "n")).longValue();
            c[0] += n;
            if (((Number) val(r, "status")).intValue() == 1) c[1] += n;
        }
        m.putIfAbsent(cur, new long[2]);
        return m.entrySet().stream().map(e -> new VersionRow(system, e.getKey(), (int) e.getValue()[0], (int) e.getValue()[1], e.getKey().equals(cur))).toList();
    }

    /** 不同数据库返回的列名大小写不同 */
    private static Object val(Map<String, Object> r, String key) {
        Object v = r.get(key);
        return v != null ? v : r.get(key.toUpperCase());
    }

    /** 当前版本中检索启用的条目。 */
    public List<Icd> search(String system, String keyword, String scope, int limit) {
        system(system);
        LambdaQueryWrapper<Icd> w = new LambdaQueryWrapper<Icd>().eq(Icd::getCodeSystem, system).eq(Icd::getCodeVersion, currentVersion(system))
                .eq(Icd::getStatus, 1);
        if (Icd.DIAG.equals(system) && scope != null) {
            switch (scope) {
                case "EXTERNAL" -> w.and(x -> x.likeRight(Icd::getCode, "V").or().likeRight(Icd::getCode, "W")
                        .or().likeRight(Icd::getCode, "X").or().likeRight(Icd::getCode, "Y"));
                case "MORPH" -> w.likeRight(Icd::getCode, "M").like(Icd::getCode, "/");
                default -> w.notLike(Icd::getCode, "/");
            }
        }
        keyword(w, keyword);
        return mapper.selectList(w.orderByAsc(Icd::getCode).last("LIMIT " + Math.min(Math.max(limit, 1), 50)));
    }

    /** 当前版本中按编码批量取（含停用的，用于校验时区分"不存在"和"已停用"）。 */
    public Map<String, Icd> find(String system, Collection<String> codes) {
        Set<String> cs = new HashSet<>();
        for (String c : codes) if (c != null && !c.isBlank()) cs.add(c.trim());
        if (cs.isEmpty()) return Map.of();
        Map<String, Icd> out = new HashMap<>();
        for (Icd i : mapper.selectList(new LambdaQueryWrapper<Icd>().eq(Icd::getCodeSystem, system)
                .eq(Icd::getCodeVersion, currentVersion(system)).in(Icd::getCode, cs))) out.put(i.getCode(), i);
        return out;
    }

    /** 当前版本中名称完全一致的启用条目（带入出院诊断时自动匹配编码）。 */
    public Icd findByName(String system, String name) {
        if (name == null || name.isBlank()) return null;
        List<Icd> l = mapper.selectList(new LambdaQueryWrapper<Icd>().eq(Icd::getCodeSystem, system).eq(Icd::getCodeVersion, currentVersion(system))
                .eq(Icd::getStatus, 1).eq(Icd::getName, name.trim()).orderByAsc(Icd::getCode).last("LIMIT 1"));
        return l.isEmpty() ? null : l.get(0);
    }

    public Icd get(Long id) {
        Icd i = mapper.selectById(id);
        if (i == null) throw BizException.notFound("icd");
        return i;
    }

    @Transactional
    public Icd save(Long id, IcdForm f) {
        Icd i;
        if (id == null) {
            system(f.codeSystem());
            String v = blank(f.codeVersion()) ? currentVersion(f.codeSystem()) : f.codeVersion().trim();
            String code = req(f.code(), "code", 32);
            if (mapper.selectCount(new LambdaQueryWrapper<Icd>().eq(Icd::getCodeSystem, f.codeSystem()).eq(Icd::getCodeVersion, v)
                    .eq(Icd::getCode, code)) > 0) throw new BizException("icd.duplicate", code);
            i = new Icd();
            i.setCodeSystem(f.codeSystem());
            i.setCodeVersion(v);
            i.setCode(code);
            i.setSource(Icd.MANUAL);
            i.setStatus(1);
        } else {
            i = get(id);
        }
        fill(i, f.name(), f.genderLimit(), f.opType(), f.opLevel());
        if (id == null) mapper.insert(i); else mapper.updateById(i);
        return i;
    }

    void fill(Icd i, String name, String gender, String opType, Integer opLevel) {
        i.setName(req(name, "name", 300));
        i.setPinyin(py(i.getName()));
        String g = blank(gender) ? null : gender.trim();
        if (g != null && !g.equals("1") && !g.equals("2")) throw new BizException("error.validation", "genderLimit");
        i.setGenderLimit(g);
        if (Icd.OP.equals(i.getCodeSystem())) {
            String t = blank(opType) ? null : opType.trim();
            if (t != null && !OP_TYPES.contains(t)) throw new BizException("error.validation", "opType");
            if (opLevel != null && (opLevel < 1 || opLevel > 4)) throw new BizException("error.validation", "opLevel");
            i.setOpType(t);
            i.setOpLevel(opLevel);
        }
    }

    @Transactional
    public void setStatus(Long id, int status) {
        Icd i = get(id);
        i.setStatus(status == 1 ? 1 : 0);
        mapper.updateById(i);
    }

    // ------------------------------------------------------------------ 导入

    /** 某版本已有的编码 → ID（导入时一次取出，避免逐行查询）。 */
    Map<String, Long> codeIndex(String system, String version) {
        Map<String, Long> m = new HashMap<>();
        for (Icd i : mapper.selectList(new LambdaQueryWrapper<Icd>().select(Icd::getId, Icd::getCode)
                .eq(Icd::getCodeSystem, system).eq(Icd::getCodeVersion, version))) m.put(i.getCode(), i.getId());
        return m;
    }

    /** 导入一行：编码存在则更新名称等，否则新增（来源 = 导入）。返回是否新增。 */
    boolean upsert(Map<String, Long> index, String system, String version, String code, String name, String gender,
                   String opType, Integer opLevel, Integer status, boolean hasGender, boolean hasOpType, boolean hasOpLevel) {
        Long id = index.get(code);
        Icd i = id == null ? new Icd() : get(id);
        if (id == null) {
            i.setCodeSystem(system);
            i.setCodeVersion(version);
            i.setCode(code);
            i.setSource(Icd.IMPORT);
            i.setStatus(1);
        }
        fill(i, name == null ? i.getName() : name, hasGender ? gender : i.getGenderLimit(),
                hasOpType ? opType : i.getOpType(), hasOpLevel ? opLevel : i.getOpLevel());
        if (status != null) i.setStatus(status == 1 ? 1 : 0);
        if (id == null) { mapper.insert(i); index.put(code, i.getId()); } else mapper.updateById(i);
        return id == null;
    }

    public int backfillPinyin() {
        List<Icd> rows = mapper.selectList(new LambdaQueryWrapper<Icd>().isNull(Icd::getPinyin));
        for (Icd i : rows) { i.setPinyin(py(i.getName())); mapper.updateById(i); }
        return rows.size();
    }

    private static String py(String name) {
        String p = Pinyin.initials(name);
        return p != null && p.length() > 100 ? p.substring(0, 100) : p;
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    private static String req(String s, String field, int max) {
        if (blank(s) || s.trim().length() > max) throw new BizException("error.validation", field);
        return s.trim();
    }
}

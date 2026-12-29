package com.his.catalog;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.common.util.Pinyin;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 医疗字典通用逻辑：院内码发放（不复用）、唯一性、拼音首码、停用（不物理删除）。
 * 院内码一经保存不可修改；停用后仍可被历史业务数据引用。
 */
public abstract class CatalogService<T extends CatalogEntity> {
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9._-]{1,16}");
    protected final BaseMapper<T> mapper;
    private final SeqService seq;
    private final String seqName;
    private final Supplier<T> factory;
    private final String what;

    protected CatalogService(BaseMapper<T> mapper, SeqService seq, String seqName, Supplier<T> factory, String what) {
        this.mapper = mapper; this.seq = seq; this.seqName = seqName; this.factory = factory; this.what = what;
    }

    /** 把表单中允许修改的字段复制到实体（不含 code / status / pinyin）。 */
    protected abstract void copy(T form, T target);
    /** 业务校验，失败抛 BizException。 */
    protected void validate(T entity) {}
    /** 关键字检索时同时匹配外部编码（如 ICD 编码）的映射实体类型；null 表示不匹配。 */
    protected String mappedEntityType() { return null; }
    /** 列表默认排序列。 */
    protected String orderColumn() { return "code"; }

    public PageResult<T> page(PageQuery q, String keyword, Integer status, Consumer<QueryWrapper<T>> extra) {
        QueryWrapper<T> w = keywordWrapper(keyword).eq(status != null, "status", status);
        if (extra != null) extra.accept(w);
        w.orderByAsc(orderColumn(), "code");
        return PageResult.of(mapper.selectPage(q.toPage(), w));
    }

    /** 下拉检索：启用状态，按编码/名称/拼音首码/英文名匹配。 */
    public List<T> options(String keyword, int limit, Consumer<QueryWrapper<T>> extra) {
        QueryWrapper<T> w = keywordWrapper(keyword).eq("status", 1);
        if (extra != null) extra.accept(w);
        w.orderByAsc(orderColumn(), "code").last("LIMIT " + Math.min(Math.max(limit, 1), 100));
        return mapper.selectList(w);
    }

    private QueryWrapper<T> keywordWrapper(String keyword) {
        QueryWrapper<T> w = new QueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            w.and(x -> {
                x.likeRight("code", k).or().like("name", k).or().like("pinyin", k.toUpperCase());
                if (k.length() >= 3) x.or().apply("lower(name_en) LIKE {0}", "%" + k.toLowerCase() + "%");
                String mapped = mappedEntityType();
                if (mapped != null) x.or().apply("code IN (SELECT internal_code FROM dict_code_map WHERE entity_type = '" + mapped
                        + "' AND deleted = 0 AND status = 1 AND upper(external_code) LIKE {0})", k.toUpperCase() + "%");
            });
        }
        return w;
    }

    /** 全部启用项目（应急服务器同步用）。 */
    public List<T> activeAll() {
        return mapper.selectList(new QueryWrapper<T>().eq("status", 1).orderByAsc("code"));
    }

    public T get(Long id) {
        T t = mapper.selectById(id);
        if (t == null) throw BizException.notFound(what);
        return t;
    }

    public T findByCode(String code) {
        return code == null ? null : mapper.selectOne(new QueryWrapper<T>().eq("code", code));
    }

    public T requireByCode(String code) {
        T t = findByCode(code);
        if (t == null) throw new BizException("catalog.codeNotFound", code);
        return t;
    }

    public Map<String, T> mapByCodes(Collection<String> codes) {
        if (codes == null || codes.isEmpty()) return Map.of();
        return mapper.selectList(new QueryWrapper<T>().in("code", codes)).stream()
                .collect(Collectors.toMap(CatalogEntity::getCode, Function.identity(), (a, b) -> a));
    }

    @Transactional
    public T create(T form) {
        T t = factory.get();
        String code = form.getCode() == null ? "" : form.getCode().trim();
        if (code.isEmpty()) {
            if (seqName == null) throw new BizException("error.validation", "code");
            do { code = seq.next(seqName); } while (findByCode(code) != null);
        } else if (!CODE.matcher(code).matches()) {
            throw new BizException("catalog.invalidCode");
        } else if (mapper.exists(new QueryWrapper<T>().eq("code", code))) {
            throw new BizException("catalog.codeTaken", code);
        }
        t.setCode(code);
        t.setStatus(1);
        apply(form, t);
        mapper.insert(t);
        return t;
    }

    @Transactional
    public T update(Long id, T form) {
        T t = get(id);
        apply(form, t);
        mapper.updateById(t);
        return t;
    }

    private void apply(T form, T t) {
        if (form.getName() == null || form.getName().isBlank()) throw new BizException("error.validation", "name");
        t.setName(form.getName().trim());
        t.setNameEn(blankToNull(form.getNameEn()));
        t.setPinyin(Pinyin.initials(t.getName()));
        copy(form, t);
        validate(t);
    }

    @Transactional
    public void setStatus(Long id, int status) {
        T t = get(id);
        t.setStatus(status == 1 ? 1 : 0);
        mapper.updateById(t);
    }

    /** 回填拼音首码（演示数据、批量导入的数据可能没有拼音）。返回处理条数。 */
    @Transactional
    public int backfillPinyin() {
        List<T> rows = mapper.selectList(new QueryWrapper<T>().isNull("pinyin"));
        for (T t : rows) {
            t.setPinyin(Pinyin.initials(t.getName()));
            mapper.updateById(t);
        }
        return rows.size();
    }

    protected static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    protected static int flag(Integer v) { return v != null && v == 1 ? 1 : 0; }
    protected static void require(boolean ok, String field) { if (!ok) throw new BizException("error.validation", field); }
}

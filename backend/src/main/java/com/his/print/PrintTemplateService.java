package com.his.print;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.dict.DictService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 打印模板（PLT-08）。版式修改前保存历史版本；同一单据类型只有一个默认模板。
 * 版式 JSON 只做结构校验，渲染在前端（浏览器打印 / 本地助手静默打印）。
 */
@Service
public class PrintTemplateService {
    static final Set<String> ELEMENT_TYPES = Set.of("text", "barcode", "qrcode", "line", "rect", "table", "image");
    static final int MAX_CONTENT = 512 * 1024;
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{1,49}");
    private static final BigDecimal MAX_PAPER = new BigDecimal("1000");
    private final PrintMappers.TemplateMapper mapper;
    private final PrintMappers.HistoryMapper history;
    private final DictService dict;
    private final JsonMapper json = JsonMapper.builder().build();

    public PrintTemplateService(PrintMappers.TemplateMapper mapper, PrintMappers.HistoryMapper history, DictService dict) {
        this.mapper = mapper; this.history = history; this.dict = dict;
    }

    /** 列表不返回版式内容，减少传输。 */
    public List<PrintTemplate> list(String bizType, boolean activeOnly) {
        List<PrintTemplate> l = mapper.selectList(new LambdaQueryWrapper<PrintTemplate>()
                .eq(bizType != null && !bizType.isBlank(), PrintTemplate::getBizType, bizType)
                .eq(activeOnly, PrintTemplate::getStatus, 1)
                .orderByAsc(PrintTemplate::getBizType).orderByDesc(PrintTemplate::getIsDefault).orderByAsc(PrintTemplate::getCode));
        l.forEach(t -> t.setContent(null));
        return l;
    }

    public PrintTemplate get(Long id) {
        PrintTemplate t = mapper.selectById(id);
        if (t == null) throw BizException.notFound("template");
        return t;
    }

    /** 打印时取模板：指定 code 优先，否则取该单据类型的默认启用模板。 */
    public PrintTemplate resolve(String bizType, String code) {
        var w = new LambdaQueryWrapper<PrintTemplate>().eq(PrintTemplate::getStatus, 1);
        if (code != null && !code.isBlank()) w.eq(PrintTemplate::getCode, code);
        else w.eq(PrintTemplate::getBizType, bizType).orderByDesc(PrintTemplate::getIsDefault).orderByAsc(PrintTemplate::getId);
        PrintTemplate t = mapper.selectOne(w.last("LIMIT 1"));
        if (t == null) throw new BizException("print.noTemplate", bizType == null ? code : bizType);
        return t;
    }

    @Transactional
    public PrintTemplate create(PrintTemplate f) {
        String code = f.getCode() == null ? "" : f.getCode().trim().toUpperCase();
        if (!CODE.matcher(code).matches()) throw new BizException("print.invalidCode");
        if (mapper.exists(new LambdaQueryWrapper<PrintTemplate>().eq(PrintTemplate::getCode, code))) throw new BizException("catalog.codeTaken", code);
        PrintTemplate t = new PrintTemplate();
        t.setCode(code);
        t.setBizType(f.getBizType());
        if (t.getBizType() == null || !dict.exists("PRINT_BIZ_TYPE", t.getBizType())) throw new BizException("error.validation", "bizType");
        applyMeta(f, t);
        applyLayout(f, t);
        t.setContent(f.getContent() == null || f.getContent().isBlank() ? "{\"elements\":[]}" : t.getContent());
        t.setRevision(1);
        t.setStatus(1);
        boolean first = !mapper.exists(new LambdaQueryWrapper<PrintTemplate>().eq(PrintTemplate::getBizType, t.getBizType()));
        t.setIsDefault(first ? 1 : 0);
        mapper.insert(t);
        return t;
    }

    /** 复制为新模板（常用于在默认模板基础上修改）。 */
    @Transactional
    public PrintTemplate copy(Long id, String code, String name) {
        PrintTemplate src = get(id);
        PrintTemplate f = new PrintTemplate();
        f.setCode(code);
        f.setName(name);
        f.setNameEn(src.getNameEn());
        f.setBizType(src.getBizType());
        f.setPaperWidth(src.getPaperWidth());
        f.setPaperHeight(src.getPaperHeight());
        f.setContent(src.getContent());
        f.setRemark(src.getRemark());
        return create(f);
    }

    /** 修改名称等基本信息（不改版式、不增加修订号）。 */
    @Transactional
    public PrintTemplate updateMeta(Long id, PrintTemplate f) {
        PrintTemplate t = get(id);
        applyMeta(f, t);
        mapper.updateById(t);
        return t;
    }

    /** 保存版式：旧版式写入历史，修订号 +1。 */
    @Transactional
    public PrintTemplate saveLayout(Long id, PrintTemplate f) {
        PrintTemplate t = get(id);
        PrintTemplateHistory h = new PrintTemplateHistory();
        h.setTemplateId(t.getId());
        h.setRevision(t.getRevision());
        h.setPaperWidth(t.getPaperWidth());
        h.setPaperHeight(t.getPaperHeight());
        h.setContent(t.getContent());
        history.insert(h);
        applyLayout(f, t);
        t.setRevision(t.getRevision() + 1);
        mapper.updateById(t);
        return t;
    }

    public List<PrintTemplateHistory> history(Long id) {
        return history.selectList(new LambdaQueryWrapper<PrintTemplateHistory>().eq(PrintTemplateHistory::getTemplateId, id)
                .orderByDesc(PrintTemplateHistory::getRevision));
    }

    /** 恢复到历史版本（当前版式同样先存入历史）。 */
    @Transactional
    public PrintTemplate restore(Long id, Long historyId) {
        PrintTemplateHistory h = history.selectById(historyId);
        if (h == null || !h.getTemplateId().equals(id)) throw BizException.notFound("history");
        PrintTemplate f = new PrintTemplate();
        f.setPaperWidth(h.getPaperWidth());
        f.setPaperHeight(h.getPaperHeight());
        f.setContent(h.getContent());
        return saveLayout(id, f);
    }

    @Transactional
    public void setDefault(Long id) {
        PrintTemplate t = get(id);
        if (t.getStatus() != 1) throw new BizException("print.disabledCannotDefault");
        for (PrintTemplate o : mapper.selectList(new LambdaQueryWrapper<PrintTemplate>()
                .eq(PrintTemplate::getBizType, t.getBizType()).eq(PrintTemplate::getIsDefault, 1).ne(PrintTemplate::getId, id))) {
            o.setIsDefault(0);
            mapper.updateById(o);
        }
        t.setIsDefault(1);
        mapper.updateById(t);
    }

    @Transactional
    public void setStatus(Long id, int status) {
        PrintTemplate t = get(id);
        if (status != 1 && t.getIsDefault() == 1) throw new BizException("print.defaultCannotDisable");
        t.setStatus(status == 1 ? 1 : 0);
        mapper.updateById(t);
    }

    private void applyMeta(PrintTemplate f, PrintTemplate t) {
        if (f.getName() == null || f.getName().isBlank()) throw new BizException("error.validation", "name");
        t.setName(f.getName().trim());
        t.setNameEn(f.getNameEn() == null || f.getNameEn().isBlank() ? null : f.getNameEn().trim());
        t.setRemark(f.getRemark());
    }

    private void applyLayout(PrintTemplate f, PrintTemplate t) {
        if (!validPaper(f.getPaperWidth()) || !validPaper(f.getPaperHeight())) throw new BizException("print.invalidPaper");
        t.setPaperWidth(f.getPaperWidth());
        t.setPaperHeight(f.getPaperHeight());
        if (f.getContent() != null && !f.getContent().isBlank()) {
            validateContent(f.getContent());
            t.setContent(f.getContent());
        }
    }

    private static boolean validPaper(BigDecimal v) {
        return v != null && v.compareTo(BigDecimal.TEN) >= 0 && v.compareTo(MAX_PAPER) <= 0;
    }

    void validateContent(String content) {
        if (content.length() > MAX_CONTENT) throw new BizException("print.contentTooLarge");
        JsonNode root;
        try {
            root = json.readTree(content);
        } catch (Exception e) {
            throw new BizException("print.invalidContent");
        }
        JsonNode els = root == null ? null : root.get("elements");
        if (els == null || !els.isArray()) throw new BizException("print.invalidContent");
        for (JsonNode e : els) {
            if (!e.isObject() || !e.hasNonNull("type") || !ELEMENT_TYPES.contains(e.get("type").asString())) throw new BizException("print.invalidContent");
            for (String k : List.of("x", "y", "w", "h")) if (e.has(k) && !e.get(k).isNumber()) throw new BizException("print.invalidContent");
            if ("table".equals(e.get("type").asString()) && (!e.has("columns") || !e.get("columns").isArray())) throw new BizException("print.invalidContent");
        }
    }
}

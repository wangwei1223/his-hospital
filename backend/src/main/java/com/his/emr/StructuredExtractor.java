package com.his.emr;

import com.his.common.exception.BizException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 从编辑器文档（canvas-editor 的 {header, main, footer} JSON）中提取结构化数据：
 * 每个带 conceptId（数据元）的控件 → 显示文本与选项代码。由服务端提取，不信任前端另报的数据。
 * 同时找出标为必填却未填写的控件，提交时据此拒绝。
 */
public final class StructuredExtractor {
    private StructuredExtractor() {}

    /** @param code 下拉/单选/复选的选项代码（多个用逗号分隔），文本控件为 null */
    private static final java.util.Set<String> CHOICE = java.util.Set.of("select", "checkbox", "radio");

    public record Value(String text, String code, String type) {}

    public record Result(Map<String, Value> values, List<String> missingRequired) {}

    public static Result extract(JsonMapper json, String content) {
        JsonNode root;
        try {
            root = json.readTree(content);
        } catch (RuntimeException e) {
            throw new BizException("emr.badContent");
        }
        if (root == null || !root.isObject() || !root.path("main").isArray()) throw new BizException("emr.badContent");
        Map<String, Value> values = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        walk(root, values, missing);
        return new Result(values, missing);
    }

    private static void walk(JsonNode n, Map<String, Value> values, List<String> missing) {
        if (n.isArray()) {
            for (JsonNode c : n) walk(c, values, missing);
            return;
        }
        if (!n.isObject()) return;
        if ("control".equals(n.path("type").asString("")) && n.path("control").isObject()) {
            JsonNode c = n.path("control");
            String concept = c.path("conceptId").asString("");
            String type = c.path("type").asString("text");
            String code = c.hasNonNull("code") && !c.path("code").asString().isBlank() ? c.path("code").asString() : null;
            // 选择类控件的 value 含全部选项文字（复选框），以选中代码对应的选项为准
            String text = CHOICE.contains(type) ? (code == null ? "" : labels(c.path("valueSets"), code)) : text(c.path("value"));
            boolean empty = text.isBlank() && (code == null || code.isBlank());
            if (!concept.isEmpty()) {
                // 同一数据元出现多次（如页眉和正文都有患者姓名）时保留第一个非空值
                Value prev = values.get(concept);
                if (prev == null || (prev.text().isBlank() && !empty)) values.put(concept, new Value(text, code, type));
            }
            if (c.path("required").asBoolean(false) && empty && !c.path("hide").asBoolean(false))
                missing.add(concept.isEmpty() ? c.path("placeholder").asString("?") : concept);
            return;
        }
        for (String k : n.propertyNames()) walk(n.get(k), values, missing);
    }

    private static String text(JsonNode arr) {
        if (!arr.isArray()) return "";
        StringBuilder b = new StringBuilder();
        for (JsonNode e : arr) b.append(e.path("value").asString(""));
        return b.toString().replace("\u200b", "").trim();
    }

    private static String labels(JsonNode sets, String code) {
        if (!sets.isArray()) return "";
        List<String> out = new ArrayList<>();
        for (String c : code.split(",")) {
            for (JsonNode s : sets) if (c.equals(s.path("code").asString())) out.add(s.path("value").asString(""));
        }
        return String.join("、", out);
    }
}

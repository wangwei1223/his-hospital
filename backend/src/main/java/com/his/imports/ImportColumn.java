package com.his.imports;

import java.util.List;

/**
 * 导入模板的一列。key 与实体字段同名，便于把"输入有误：字段"类错误翻译成列名。
 * ENUM：固定选项；DICT：取值来自 dict_item；两者都可以填编码，也可以填中文或英文名称。
 */
public record ImportColumn(String key, String zh, String en, Kind kind, boolean isRequired, int maxLen,
                           List<Option> options, String dictType, String hintZh, String hintEn, boolean newOnly) {

    public enum Kind { TEXT, INT, DECIMAL, DATE, DATETIME, BOOL, ENUM, DICT }

    public record Option(String code, String zh, String en) {}

    public static ImportColumn text(String key, String zh, String en, int maxLen) {
        return new ImportColumn(key, zh, en, Kind.TEXT, false, maxLen, List.of(), null, null, null, false);
    }
    public static ImportColumn integer(String key, String zh, String en) {
        return new ImportColumn(key, zh, en, Kind.INT, false, 0, List.of(), null, null, null, false);
    }
    public static ImportColumn decimal(String key, String zh, String en) {
        return new ImportColumn(key, zh, en, Kind.DECIMAL, false, 0, List.of(), null, null, null, false);
    }
    public static ImportColumn date(String key, String zh, String en) {
        return new ImportColumn(key, zh, en, Kind.DATE, false, 0, List.of(), null, null, null, false);
    }
    public static ImportColumn dateTime(String key, String zh, String en) {
        return new ImportColumn(key, zh, en, Kind.DATETIME, false, 0, List.of(), null, null, null, false);
    }
    public static ImportColumn bool(String key, String zh, String en) {
        return new ImportColumn(key, zh, en, Kind.BOOL, false, 0, List.of(), null, null, null, false);
    }
    public static ImportColumn options(String key, String zh, String en, Option... options) {
        return new ImportColumn(key, zh, en, Kind.ENUM, false, 0, List.of(options), null, null, null, false);
    }
    public static ImportColumn dict(String key, String zh, String en, String dictType) {
        return new ImportColumn(key, zh, en, Kind.DICT, false, 0, List.of(), dictType, null, null, false);
    }
    public static Option opt(String code, String zh, String en) { return new Option(code, zh, en); }

    public ImportColumn required() {
        return new ImportColumn(key, zh, en, kind, true, maxLen, options, dictType, hintZh, hintEn, false);
    }
    /** 新增时必填：按编码更新已有条目时可以留空（留空保持原值）。由导入类型在新增行上调用 {@link ImportType#requireForNew} 检查。 */
    public ImportColumn requiredForNew() {
        return new ImportColumn(key, zh, en, kind, false, maxLen, options, dictType, hintZh, hintEn, true);
    }
    public ImportColumn hint(String zh, String en) {
        return new ImportColumn(key, this.zh, this.en, kind, isRequired, maxLen, options, dictType, zh, en, newOnly);
    }
    /** 模板表头是否标 *（必填或新增时必填）。 */
    public boolean starred() { return isRequired || newOnly; }
    public String label(boolean english) { return english ? en : zh; }
    public String hint(boolean english) { return english ? hintEn : hintZh; }
}

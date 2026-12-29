package com.his.imports;

import com.his.common.exception.BizException;

import java.util.List;
import java.util.Map;

/**
 * 一种可导入的数据。实现类放在数据所属的模块中，只通过本模块的 Service 写数据，
 * 因此导入与界面录入执行同一套校验。
 */
public interface ImportType {
    enum Outcome { CREATED, UPDATED }

    /** 类型编码，如 DRUG。 */
    String code();
    /** 分组：ORG（系统管理员）/ CATALOG（字典维护）。 */
    String group();
    String name(boolean english);
    /** 导入所需权限（与界面维护同一权限）。 */
    String permission();
    List<ImportColumn> columns();
    /** 导入规则说明，显示在模板的说明页和导入页面。 */
    List<String> notes(boolean english);
    /** 排序号（页面显示顺序）。 */
    int sortNo();
    /** 每个文件的最大行数。 */
    default int maxRows() { return ExcelIO.MAX_ROWS; }

    /**
     * 处理一行。出错时抛 BizException，整行记为错误。
     * state 在一次导入内共享，可用于跨行累积（如同一诊疗项目的多行收费组成）。
     */
    Outcome apply(ImportRow row, Map<String, Object> state);

    /** 新增行检查"新增时必填"列（{@link ImportColumn#requiredForNew}）；缺失时抛 import.requiredForNew，参数为缺失列的 key（逗号分隔）。 */
    default void requireForNew(ImportRow r) {
        String missing = columns().stream().filter(ImportColumn::newOnly).filter(c -> !r.has(c.key()))
                .map(ImportColumn::key).collect(java.util.stream.Collectors.joining(","));
        if (!missing.isEmpty()) throw new BizException("import.requiredForNew", missing);
    }
}

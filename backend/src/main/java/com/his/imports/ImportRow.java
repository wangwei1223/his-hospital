package com.his.imports;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

/**
 * 一行已转换好类型的数据。has(key) 表示该单元格有值；
 * 更新已有数据时，没有这一列或单元格为空都保持原值（批量导入不做"清空"，避免误删数据）。
 */
public record ImportRow(int rowNum, Map<String, Object> values, Set<String> present) {
    public boolean has(String key) { return present.contains(key); }
    public Object get(String key) { return values.get(key); }
    public String str(String key) { return (String) values.get(key); }
    public BigDecimal dec(String key) { return (BigDecimal) values.get(key); }
    public Integer integer(String key) { return (Integer) values.get(key); }
    /** 是/否 列：1 / 0 / null。 */
    public Integer flag(String key) { return (Integer) values.get(key); }
    public LocalDate date(String key) { return (LocalDate) values.get(key); }
    public LocalDateTime dateTime(String key) { return (LocalDateTime) values.get(key); }
}

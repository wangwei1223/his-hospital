package com.his.integrity;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 可封签的关键单据。由拥有单据表的业务模块实现（完整性模块不直接读业务表）。
 * 规范串只包含进入终态后不应再变化的字段；状态等会合法变化的字段不纳入。
 */
public interface SealSource {
    String bizType();

    /** 当前应纳入封签的明细 ID，形如 "c:1,2;p:3"（无明细返回 ""）。封签时调用并保存。 */
    String members(long id);

    /** 按封签时保存的明细 ID 用当前数据重算规范串；明细缺失写入 MISSING 标记。单据不存在返回 null。 */
    String canonical(long id, String members);

    /** 处于终态、应当有封签的单据 ID：afterId 之后按 ID 升序最多 limit 条。 */
    List<Long> finalIds(long afterId, int limit);

    /** 页面显示用的单据编号（结算单号、文书标题等）。 */
    Map<Long, String> labels(Collection<Long> ids);
}

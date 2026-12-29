package com.his.billing;

import java.util.Collection;
import java.util.Map;

/**
 * 业务模块决定自己的费用能否收取（如处方须药师审核通过、未过期）。收费处列待缴费时显示原因并不可勾选，生成收费单时再校验。
 */
public interface ChargePayableGuard {
    String sourceType();

    /** 不能收费的单据：sourceId → 原因码（前端按 enums.payBlock.* 显示）。 */
    Map<Long, String> blocked(Collection<Long> sourceIds);
}

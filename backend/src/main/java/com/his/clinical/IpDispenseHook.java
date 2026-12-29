package com.his.clinical;

import java.util.Collection;
import java.util.Map;

/**
 * 住院药品的领药 / 发药状态（由药房模块实现）。医嘱模块执行药品前据此校验已发药，执行页显示领药状态。
 */
public interface IpDispenseHook {
    String REQUESTED = "REQUESTED", DISPENSED = "DISPENSED";

    /** 执行记录 id → REQUESTED 已申请待发 / DISPENSED 已发药；未领的不在结果里。 */
    Map<Long, String> states(Collection<Long> execIds);
}

package com.his.ext.exam;

/**
 * LIS/PACS 回传事件的业务处理（检查检验模块实现）。必须幂等：同一状态可能重复通知。
 * 抛异常表示处理失败，应答 AE，对方稍后重发。
 */
public interface ExamListener {
    void onEvent(ExamGateway.Event event);
}

package com.his.ipd;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 转科、出院时其他模块（医嘱、药房）参与的检查与处理。由依赖住院模块的模块实现（住院模块不反向依赖它们）。
 * 回调在住院模块的事务内执行。
 */
public interface AdmissionHook {

    /** 一项核对结果。level：BLOCK 必须处理完才能办理 / WARN 提醒。code 对应前端文案，args 为参数（数量、名称等）。 */
    record Issue(String code, String level, int count, List<String> details) {
        public static final String BLOCK = "BLOCK", WARN = "WARN";
        public static Issue block(String code, List<String> details) { return new Issue(code, BLOCK, details.size(), details); }
        public static Issue warn(String code, List<String> details) { return new Issue(code, WARN, details.size(), details); }
        /** 明细只列前若干条时，count 给总数。 */
        public static Issue block(String code, List<String> details, int count) { return new Issue(code, BLOCK, count, details); }
        public static Issue warn(String code, List<String> details, int count) { return new Issue(code, WARN, count, details); }
    }

    /** 办理转出前的核对。 */
    default List<Issue> transferIssues(Long admissionId, LocalDateTime at) { return List.of(); }

    /** 出院核对。at 为出院时间。 */
    default List<Issue> dischargeIssues(Long admissionId, LocalDateTime at) { return List.of(); }

    /** 办理转出：停止长期医嘱等。 */
    default void onTransferOut(Long admissionId, Long orderId, LocalDateTime at) {}

    /** 出院核对通过：停止全部医嘱等。 */
    default void onDischarge(Long admissionId, Long orderId, LocalDateTime at) {}
}

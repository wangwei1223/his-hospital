package com.his.audit;

import java.lang.annotation.*;

/**
 * 标注需要记录审计日志的操作。方法第一个 Long/String 参数视为目标 ID。
 * 不记录请求参数内容，避免敏感信息进入日志。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Audited {
    String action();
    String module();
    String targetType() default "";
}

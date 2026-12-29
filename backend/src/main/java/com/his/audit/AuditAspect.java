package com.his.audit;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

@Aspect
@Component
public class AuditAspect {
    private final AuditService audit;
    public AuditAspect(AuditService audit) { this.audit = audit; }

    @Around("@annotation(a)")
    public Object around(ProceedingJoinPoint pjp, Audited a) throws Throwable {
        String target = null;
        for (Object arg : pjp.getArgs()) {
            if (arg instanceof Long || arg instanceof String) { target = String.valueOf(arg); break; }
        }
        String detail = pjp.getSignature().getDeclaringType().getSimpleName() + "." + pjp.getSignature().getName();
        try {
            Object r = pjp.proceed();
            if (target == null) target = extractId(r);
            audit.record(a.action(), a.module(), a.targetType(), target, detail, true, null);
            return r;
        } catch (Throwable t) {
            audit.record(a.action(), a.module(), a.targetType(), target, detail, false, t.getMessage());
            throw t;
        }
    }

    /** 新建操作没有入参 ID，从返回值中取 id。 */
    private static String extractId(Object r) {
        if (r == null) return null;
        try {
            Object data = r;
            if (r instanceof com.his.common.api.ApiResult<?> ar) data = ar.data();
            if (data == null) return null;
            if (data instanceof Long || data instanceof String) return String.valueOf(data);
            var m = data.getClass().getMethod(data.getClass().isRecord() ? "id" : "getId");
            Object v = m.invoke(data);
            return v == null ? null : String.valueOf(v);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }
}

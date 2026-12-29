package com.his.audit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.*;

import java.lang.reflect.Method;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 等保：审计覆盖全部变更。扫描所有 Controller，写操作（POST/PUT/DELETE/PATCH）必须标 @Audited；
 * 例外须在下方登记理由（由服务层自行记审计，或不改变业务数据）。
 */
class AuditCoverageTest {

    /** 例外：方法 → 理由。 */
    private static final Map<String, String> EXEMPT = Map.ofEntries(
            // 登录、登出、改口令、双因素：AuthService / MfaService 自行记审计（含失败），且不能把口令、密钥写进审计
            Map.entry("AuthController#login", "AuthService 记 LOGIN"),
            Map.entry("AuthController#loginMfa", "AuthService 记 LOGIN"),
            Map.entry("AuthController#logout", "AuthService 记 LOGOUT"),
            Map.entry("AuthController#changePassword", "AuthService 记 CHANGE_PASSWORD"),
            Map.entry("AuthController#locale", "界面语言偏好，非业务数据"),
            Map.entry("AuthController#mfaSetup", "MfaService 记 MFA_SETUP"),
            Map.entry("AuthController#mfaEnable", "MfaService 记 MFA_ENABLE"),
            Map.entry("AuthController#mfaRecovery", "MfaService 记 MFA_RECOVERY_REGEN"),
            Map.entry("ParamController#update", "控制器内记审计（含旧值 -> 新值）"),
            Map.entry("EmgController#upload", "EmgMainService 记 EMG_UPLOAD_RECEIVED（免登录接口，避免把同步密钥记为目标 ID）"),
            Map.entry("PaymentNotifyHandler#notify", "支付平台回调：外部调用日志 + SettlementService 记 SETTLE_COMPLETE"),
            Map.entry("BillingController#refresh", "轮询支付结果；结算完成由 SettlementService 记 SETTLE_COMPLETE"),
            // 以下为 POST 形式的计算、校验、查询，不改变数据
            Map.entry("BillingController#preSettle", "医保预结算试算，不落库"),
            Map.entry("ClinicController#checkRx", "处方合理用药校验"),
            Map.entry("InpatientOrderController#check", "医嘱合理用药校验"),
            Map.entry("FrontPageController#check", "病案首页校验"),
            Map.entry("IpdController#insPerson", "医保人员信息查询"),
            Map.entry("PatientController#duplicates", "疑似重复档案查询"),
            // 外部系统模拟器（一期模拟医保、支付平台本身的接口，不是 HIS 业务操作）
            Map.entry("SimController#insQuery", "模拟器"),
            Map.entry("SimController#insQuerySettle", "模拟器"),
            Map.entry("SimController#insRecon", "模拟器"),
            Map.entry("SimController#payBill", "模拟器"),
            Map.entry("SimController#payQuery", "模拟器")
    );

    @Test
    void everyWriteEndpointIsAudited() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<String> missing = new ArrayList<>();
        int writes = 0;
        for (BeanDefinition bd : scanner.findCandidateComponents("com.his")) {
            Class<?> c = Class.forName(bd.getBeanClassName());
            for (Method m : c.getDeclaredMethods()) {
                if (!isWrite(m)) continue;
                writes++;
                String key = c.getSimpleName() + "#" + m.getName();
                if (m.isAnnotationPresent(Audited.class) || EXEMPT.containsKey(key)) continue;
                missing.add(c.getName() + "#" + m.getName());
            }
        }
        Collections.sort(missing);
        assertThat(writes).isGreaterThan(100);
        assertThat(missing).as("写操作缺少 @Audited（或在 EXEMPT 登记理由）").isEmpty();
    }

    private static boolean isWrite(Method m) {
        if (m.isAnnotationPresent(PostMapping.class) || m.isAnnotationPresent(PutMapping.class)
                || m.isAnnotationPresent(DeleteMapping.class) || m.isAnnotationPresent(PatchMapping.class)) return true;
        RequestMapping rm = m.getAnnotation(RequestMapping.class);
        if (rm == null) return false;
        if (rm.method().length == 0) return true;
        return Arrays.stream(rm.method()).anyMatch(x -> x != RequestMethod.GET && x != RequestMethod.HEAD && x != RequestMethod.OPTIONS);
    }
}

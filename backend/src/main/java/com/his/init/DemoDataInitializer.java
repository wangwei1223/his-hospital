package com.his.init;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.PageQuery;
import com.his.common.crypto.SmCrypto;
import com.his.org.DeptService;
import com.his.org.StaffService;
import com.his.system.entity.User;
import com.his.system.mapper.GrantMapper;
import com.his.system.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 演示环境：创建虚拟医院的业务人员与账号（姓名均为虚构）。
 * 仅在 his.demo.enabled=true 时运行，演示账号不强制改口令，方便演示。
 */
@Slf4j
@Component
@Order(2)
@ConditionalOnProperty(name = "his.demo.enabled", havingValue = "true")
public class DemoDataInitializer implements ApplicationRunner {
    private final UserMapper users;
    private final GrantMapper grants;
    private final StaffService staffService;
    private final SmCrypto crypto;
    private final String password;
    private final DeptService depts;
    private final com.his.system.service.MfaService mfa;
    private final String mfaSecret;

    /** 演示三员账号共用的公开演示 TOTP 密钥（写在测试说明里，测试人员加到手机认证器或脚本计算动态码）。正式环境不创建这些账号。 */
    public static final String DEMO_MFA_SECRET = "HISDEMOMFADEVONLYSECRET234567ABC";

    public DemoDataInitializer(UserMapper users, GrantMapper grants, StaffService staffService, SmCrypto crypto,
                               @Value("${his.demo.password}") String password, DeptService depts,
                               com.his.system.service.MfaService mfa,
                               @Value("${his.demo.mfa-secret:" + DEMO_MFA_SECRET + "}") String mfaSecret) {
        this.mfa = mfa; this.mfaSecret = mfaSecret;
        this.users = users; this.grants = grants; this.staffService = staffService; this.crypto = crypto; this.password = password;
        this.depts = depts;
    }

    /** username, 姓名, 英文名, 性别, 科室ID, 人员类型, 职称, 角色ID, 执业证书剩余天数（null=无证书，负数=已过期）, 数据范围科室 */
    private record Demo(String username, String name, String nameEn, String gender, long deptId, String type,
                        String title, List<Long> roles, Integer licenseDays, List<Long> scopes) {}

    private static Demo acct(String u, String name, String en, String g, long dept, String type, String title,
                             List<Long> roles, Integer lic, List<Long> scopes) {
        return new Demo(u, name, en, g, dept, type, title, roles, lic, scopes);
    }

    /** 只建人员档案、暂不开账号（医技等模块上线后再开通）。同科室同名视为已存在。 */
    private static Demo staff(String name, String en, String g, long dept, String type, String title, Integer lic) {
        return new Demo(null, name, en, g, dept, type, title, List.of(), lic, List.of());
    }

    private static final List<Long> OPD_DEPTS = List.of(100L, 101L, 102L, 103L, 104L, 105L, 106L, 107L);

    private static final List<Demo> DEMOS = List.of(
            // ---- 临床医生（12 门诊医生，13 住院医生）
            acct("doc_nk", "张明", "Zhang Ming", "1", 100, "DOCTOR", "233", List.of(12L), 400, List.of(100L)),
            acct("doc_nk_zr", "高志远", "Gao Zhiyuan", "1", 100, "DOCTOR", "231", List.of(12L, 13L), 400, List.of(100L, 200L)),
            acct("doc_ward", "赵磊", "Zhao Lei", "1", 100, "DOCTOR", "234", List.of(13L), 400, List.of(100L, 200L)),
            acct("doc_wk", "李强", "Li Qiang", "1", 101, "DOCTOR", "232", List.of(12L), 20, List.of(101L)),
            acct("doc_wk_ward", "马俊", "Ma Jun", "1", 101, "DOCTOR", "233", List.of(13L), 400, List.of(101L, 201L)),
            acct("doc_fck", "林慧", "Lin Hui", "2", 102, "DOCTOR", "232", List.of(12L, 13L), 400, List.of(102L, 202L)),
            acct("doc_ek", "王芳", "Wang Fang", "2", 103, "DOCTOR", "233", List.of(12L), 400, List.of(103L)),
            acct("doc_ek_ward", "罗佳", "Luo Jia", "2", 103, "DOCTOR", "234", List.of(13L), 400, List.of(103L, 202L)),
            acct("doc_zyk", "杨振华", "Yang Zhenhua", "1", 104, "DOCTOR", "233", List.of(12L), 400, List.of(104L)),
            acct("doc_jzk", "徐斌", "Xu Bin", "1", 105, "DOCTOR", "234", List.of(12L), 400, List.of(105L)),
            acct("doc_kf", "朱丽娜", "Zhu Lina", "2", 106, "DOCTOR", "233", List.of(12L), 400, List.of(106L)),
            acct("doc_wgk", "胡建国", "Hu Jianguo", "1", 107, "DOCTOR", "232", List.of(12L), 400, List.of(107L)),
            acct("doc_tj", "郭晓梅", "Guo Xiaomei", "2", 108, "DOCTOR", "233", List.of(12L), 400, List.of(108L)),
            // ---- 护士（14 分诊护士，15 病区护士）
            acct("nurse_triage", "陈静", "Chen Jing", "2", 105, "NURSE", "254", List.of(14L), 400, OPD_DEPTS),
            acct("nurse_jz", "邓佳", "Deng Jia", "2", 105, "NURSE", "255", List.of(14L), 400, List.of(105L)),
            acct("nurse_hn_nk", "曹红", "Cao Hong", "2", 200, "NURSE", "253", List.of(15L, 25L), 400, List.of(200L)),
            acct("nurse_ward", "刘婷", "Liu Ting", "2", 200, "NURSE", "254", List.of(15L), 400, List.of(200L)),
            acct("nurse_wk", "谢雨", "Xie Yu", "2", 201, "NURSE", "254", List.of(15L), 400, List.of(201L)),
            acct("nurse_fe", "韩梅", "Han Mei", "2", 202, "NURSE", "254", List.of(15L), 400, List.of(202L)),
            // ---- 收费
            acct("cashier", "周敏", "Zhou Min", "2", 500, "CASHIER", null, List.of(11L), null, List.of(500L)),
            acct("cashier2", "蔡琳", "Cai Lin", "2", 500, "CASHIER", null, List.of(11L), null, List.of(500L)),
            acct("cashier_ip", "潘洁", "Pan Jie", "2", 501, "CASHIER", null, List.of(11L, 24L), null, List.of(501L)),
            // ---- 药学与库房
            acct("pharm", "吴刚", "Wu Gang", "1", 400, "PHARMACIST", "244", List.of(16L), 400, List.of(400L, 402L)),
            acct("pharm_ip", "彭飞", "Peng Fei", "1", 401, "PHARMACIST", "244", List.of(16L), 400, List.of(401L)),
            acct("pharm_zy", "蒋芸", "Jiang Yun", "2", 402, "PHARMACIST", "243", List.of(16L), 400, List.of(402L)),
            acct("warehouse", "郑涛", "Zheng Tao", "1", 410, "PHARMACIST", "243", List.of(17L), 400, List.of(410L)),
            acct("supply", "董亮", "Dong Liang", "1", 411, "OTHER", null, List.of(17L), null, List.of(411L)),
            // ---- 职能科室
            // 候诊区叫号屏终端（只能看叫号屏）
            acct("screen", "门诊叫号屏", "OPD Queue Screen", "9", 600, "OTHER", null, List.of(23L), null, List.of()),
            acct("opd_office", "宋洁", "Song Jie", "2", 600, "OTHER", null, List.of(22L), null, List.of()),
            acct("qc", "孙丽", "Sun Li", "2", 603, "OTHER", null, List.of(18L), null, List.of()),
            acct("finance", "钱伟", "Qian Wei", "1", 602, "ADMIN", null, List.of(19L), null, List.of()),
            acct("leader", "冯院长", "Director Feng", "1", 600, "DOCTOR", "231", List.of(20L), 400, List.of()),
            acct("catalog", "何雪", "He Xue", "2", 601, "ADMIN", null, List.of(21L), null, List.of()),
            acct("hr", "江蓉", "Jiang Rong", "2", 600, "ADMIN", null, List.of(26L), null, List.of()),
            // 开发/演示用系统管理员（角色 1），仅演示环境创建；正式环境只用 AdminInitializer 的三员账号
            acct("devadmin", "林开发", "Lin Kaifa", "1", 601, "ADMIN", null, List.of(1L), null, List.of()),
            // 开发/演示用安全管理员、审计管理员（角色 2、3），便于测试授权、解锁和审计；正式环境不创建
            acct("devsec", "方宁", "Fang Ning", "2", 601, "ADMIN", null, List.of(2L), null, List.of()),
            acct("devaudit", "陆晨", "Lu Chen", "1", 601, "ADMIN", null, List.of(3L), null, List.of()),
            // ---- 只建档案、暂不开账号：医技科室、手术室、医务科
            staff("田伟", "Tian Wei", "1", 300, "TECHNICIAN", "263", 400),
            staff("邹蕾", "Zou Lei", "2", 300, "TECHNICIAN", "264", 400),
            staff("石峰", "Shi Feng", "1", 301, "DOCTOR", "233", 400),
            staff("白杰", "Bai Jie", "1", 301, "TECHNICIAN", "264", -10),
            staff("程琳", "Cheng Lin", "2", 302, "DOCTOR", "233", 400),
            staff("余婷", "Yu Ting", "2", 303, "TECHNICIAN", "263", 400),
            staff("傅强", "Fu Qiang", "1", 304, "DOCTOR", "232", 400),
            staff("夏雪", "Xia Xue", "2", 304, "NURSE", "253", 400),
            staff("秦松", "Qin Song", "1", 305, "DOCTOR", "233", 400),
            staff("袁凯", "Yuan Kai", "1", 600, "ADMIN", null, null),
            // ---- 病区、急诊护士（排班用，暂不开账号）
            staff("沈琪", "Shen Qi", "2", 200, "NURSE", "254", 400),
            staff("唐悦", "Tang Yue", "2", 200, "NURSE", "255", 400),
            staff("苏晴", "Su Qing", "2", 200, "NURSE", "255", 25),
            staff("汪洁", "Wang Jie", "2", 201, "NURSE", "253", 400),
            staff("姚丹", "Yao Dan", "2", 201, "NURSE", "255", 400),
            staff("黎娜", "Li Na", "2", 202, "NURSE", "254", 400),
            staff("廖芬", "Liao Fen", "2", 202, "NURSE", "255", 400),
            staff("卢敏", "Lu Min", "2", 105, "NURSE", "254", 400));

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int created = 0;
        for (Demo d : DEMOS) {
            if (d.username() == null) {
                // 只建档案：同科室同名已存在则跳过（含已停用）
                boolean exists = staffService.page(new PageQuery(), d.name(), d.deptId(), null, null).records().stream()
                        .anyMatch(x -> x.name().equals(d.name()));
                if (!exists) { createStaff(d, d.nameEn().replace(" ", "").toUpperCase()); created++; }
                continue;
            }
            if (users.exists(new LambdaQueryWrapper<User>().eq(User::getUsername, d.username()))) continue;
            Long staffId = createStaff(d, d.username().toUpperCase());

            User u = new User();
            u.setUsername(d.username());
            u.setDisplayName(d.name());
            u.setStaffId(staffId);
            u.setStatus(User.ACTIVE);
            u.setFailCount(0);
            u.setLocale("zh-CN");
            u.setPasswordHash(crypto.hashPassword(password));
            u.setPwdChangedAt(LocalDateTime.now());
            u.setMustChangePwd(0);
            users.insert(u);
            d.roles().forEach(r -> grants.insertUserRole(u.getId(), r));
            d.scopes().forEach(s -> grants.insertUserScope(u.getId(), s));
            created++;
        }
        log.info("Demo staff and accounts: {} defined, {} created this run (password from his.demo.password).", DEMOS.size(), created);
        setDirectors();
        // 演示三员账号预先绑定演示 TOTP 密钥（已绑定的不覆盖，例如测试人员自己换绑过）
        for (String name : List.of("devadmin", "devsec", "devaudit")) {
            User u = users.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, name));
            if (u != null && mfa.enrollDemo(u.getId(), mfaSecret)) log.info("Demo account {} enrolled with the demo TOTP secret.", name);
        }
    }

    /** 科室主任（危急值超时提醒对象）：只在未设置时填写，不覆盖使用者的修改。 */
    private static final Map<Long, String> DIRECTORS = Map.of(100L, "doc_nk_zr", 101L, "doc_wk", 102L, "doc_fck", 103L, "doc_ek");

    private void setDirectors() {
        DIRECTORS.forEach((deptId, username) -> {
            User u = users.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, username));
            if (u == null || u.getStaffId() == null) return;
            try { depts.setDirectorIfAbsent(deptId, u.getStaffId()); }
            catch (RuntimeException e) { log.warn("Set demo director failed dept={}: {}", deptId, e.getMessage()); }
        });
    }

    private Long createStaff(Demo d, String licenseKey) {
        var form = new StaffService.StaffForm(d.name(), d.nameEn(), d.gender(), LocalDate.of(1985, 6, 1), d.deptId(),
                d.type(), d.title(), d.licenseDays() != null ? "LIC-DEMO-" + licenseKey : null,
                d.licenseDays() != null ? LocalDate.now().plusDays(d.licenseDays()) : null, null, null,
                LocalDate.of(2020, 1, 1));
        return staffService.save(null, form).id();
    }
}

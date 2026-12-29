package com.his.init;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.system.entity.User;
import com.his.system.mapper.GrantMapper;
import com.his.system.mapper.UserMapper;
import com.his.system.service.AuthService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 首次启动时创建三员账号（sysadmin / secadmin / auditadmin），首次登录必须修改口令。
 */
@Slf4j
@Component
@Order(1)
public class AdminInitializer implements ApplicationRunner {
    private final UserMapper users;
    private final GrantMapper grants;
    private final AuthService auth;
    private final String initialPassword;

    public AdminInitializer(UserMapper users, GrantMapper grants, AuthService auth,
                            @Value("${his.init.admin-password:}") String initialPassword) {
        this.users = users; this.grants = grants; this.auth = auth; this.initialPassword = initialPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.exists(new LambdaQueryWrapper<User>())) return;
        if (initialPassword == null || initialPassword.isBlank()) {
            log.warn("No accounts exist and HIS_INIT_ADMIN_PASSWORD is not set; administrator accounts were not created.");
            return;
        }
        create("sysadmin", "系统管理员", 1L);
        create("secadmin", "安全管理员", 2L);
        create("auditadmin", "审计管理员", 3L);
        log.info("Created administrator accounts sysadmin / secadmin / auditadmin (password change required at first login).");
    }

    private void create(String username, String name, Long roleId) {
        User u = new User();
        u.setUsername(username);
        u.setDisplayName(name);
        u.setStatus(User.ACTIVE);
        u.setFailCount(0);
        u.setLocale("zh-CN");
        u.setPasswordHash("");
        u.setMustChangePwd(1);
        users.insert(u);
        auth.applyNewPassword(users.selectById(u.getId()), initialPassword, true);
        grants.insertUserRole(u.getId(), roleId);
    }
}

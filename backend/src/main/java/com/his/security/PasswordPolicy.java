package com.his.security;

import com.his.common.exception.BizException;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Component;

/** 口令复杂度：长度不少于参数值，且包含大写、小写、数字、特殊字符中的至少 3 类，不得包含账号。 */
@Component
public class PasswordPolicy {
    private final ParamService params;
    public PasswordPolicy(ParamService params) { this.params = params; }

    public void check(String username, String password) {
        int min = params.getInt("security.password.minLength", 8);
        if (password == null || password.length() < min) throw new BizException("auth.password.tooShort", min);
        if (password.length() > 64) throw new BizException("auth.password.tooLong");
        int kinds = 0;
        if (password.chars().anyMatch(Character::isUpperCase)) kinds++;
        if (password.chars().anyMatch(Character::isLowerCase)) kinds++;
        if (password.chars().anyMatch(Character::isDigit)) kinds++;
        if (password.chars().anyMatch(c -> !Character.isLetterOrDigit(c))) kinds++;
        if (kinds < 3) throw new BizException("auth.password.weak");
        if (username != null && password.toLowerCase().contains(username.toLowerCase()))
            throw new BizException("auth.password.containsUsername");
    }
}

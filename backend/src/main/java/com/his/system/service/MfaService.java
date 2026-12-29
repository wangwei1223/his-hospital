package com.his.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.audit.AuditService;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.org.InstitutionService;
import com.his.security.CurrentUser;
import com.his.security.SessionStore;
import com.his.security.SessionUser;
import com.his.security.Totp;
import com.his.system.entity.MfaRecovery;
import com.his.system.entity.Role;
import com.his.system.entity.User;
import com.his.system.entity.UserMfa;
import com.his.system.mapper.MfaMapper.MfaRecoveryMapper;
import com.his.system.mapper.MfaMapper.UserMfaMapper;
import com.his.system.mapper.UserMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 双因素认证（SRS 7.3：管理员双因素登录）。口令通过后再验证手机认证器的动态码（TOTP），或一次性恢复码。
 * 三员角色在参数 security.mfa.adminRequired 打开时必须启用；其他账号可自愿启用，启用后同样每次登录验证。
 */
@Service
public class MfaService {
    private static final String MODULE = "AUTH";
    private static final String TICKET = "his:mfa:ticket:", PENDING = "his:mfa:pending:";
    private static final Set<String> ADMIN_KINDS = Set.of(Role.SYS_ADMIN, Role.SEC_ADMIN, Role.AUDIT_ADMIN);
    private static final String RC_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";   // 去掉易混的 I L O 0 1
    private static final int RECOVERY_COUNT = 8, WINDOW = 1;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserMfaMapper mfas;
    private final MfaRecoveryMapper recoveries;
    private final UserMapper users;
    private final SmCrypto crypto;
    private final StringRedisTemplate redis;
    private final ParamService params;
    private final AuditService audit;
    private final SessionStore sessions;
    private final InstitutionService institution;

    public MfaService(UserMfaMapper mfas, MfaRecoveryMapper recoveries, UserMapper users, SmCrypto crypto,
                      StringRedisTemplate redis, ParamService params, AuditService audit, SessionStore sessions,
                      InstitutionService institution) {
        this.mfas = mfas; this.recoveries = recoveries; this.users = users; this.crypto = crypto; this.redis = redis;
        this.params = params; this.audit = audit; this.sessions = sessions; this.institution = institution;
    }

    public record Status(boolean enabled, LocalDateTime enabledAt, boolean required, int recoveryLeft) {}
    public record Setup(String secret, String uri, String account, String issuer) {}
    public record RecoveryCodes(List<String> codes) {}
    /** 登录第二步的票据：口令已验证、等待动态码。 */
    public record Ticket(Long userId, boolean mustChangePassword) {}
    public enum Check { TOTP, RECOVERY, BAD }

    // ------------------------------------------------------------------ 查询

    public boolean enabled(Long userId) {
        UserMfa m = mfas.selectById(userId);
        return m != null && m.getSecretEnc() != null;
    }

    public boolean required(Set<String> roleKinds) {
        return params.getBool("security.mfa.adminRequired", true)
                && roleKinds != null && roleKinds.stream().anyMatch(ADMIN_KINDS::contains);
    }

    public Status status() {
        SessionUser u = CurrentUser.get();
        UserMfa m = mfas.selectById(u.userId());
        boolean on = m != null && m.getSecretEnc() != null;
        return new Status(on, on ? m.getEnabledAt() : null, required(u.roleKinds()), on ? recoveryLeft(u.userId()) : 0);
    }

    private int recoveryLeft(Long userId) {
        return Math.toIntExact(recoveries.selectCount(new LambdaQueryWrapper<MfaRecovery>().eq(MfaRecovery::getUserId, userId)
                .isNull(MfaRecovery::getUsedAt).isNull(MfaRecovery::getRevokedAt)));
    }

    // ------------------------------------------------------------------ 登录第二步

    public String issueTicket(Long userId, boolean mustChangePassword) {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        String t = HexFormat.of().formatHex(b);
        redis.opsForValue().set(TICKET + t, userId + "|" + (mustChangePassword ? 1 : 0), Duration.ofMinutes(5));
        return t;
    }

    public Ticket ticket(String ticket) {
        if (ticket == null || !ticket.matches("[0-9a-f]{48}")) return null;
        String v = redis.opsForValue().get(TICKET + ticket);
        if (v == null) return null;
        String[] p = v.split("\\|");
        return new Ticket(Long.valueOf(p[0]), "1".equals(p[1]));
    }

    public void dropTicket(String ticket) {
        if (ticket != null) redis.delete(TICKET + ticket);
    }

    /** 校验动态码（6 位数字）或恢复码；通过即占用（动态码的时间步、恢复码本身都不能再用）。 */
    public Check verify(Long userId, String code) {
        UserMfa m = mfas.selectById(userId);
        if (m == null || m.getSecretEnc() == null || code == null) return Check.BAD;
        String c = code.replaceAll("[\\s-]", "").toUpperCase();
        if (c.matches("\\d{6}")) {
            long step = Totp.match(crypto.decrypt(m.getSecretEnc()), c, Totp.nowStep(), WINDOW);
            return step >= 0 && mfas.claimStep(userId, step) == 1 ? Check.TOTP : Check.BAD;
        }
        if (c.length() != 10) return Check.BAD;
        MfaRecovery r = recoveries.selectOne(new LambdaQueryWrapper<MfaRecovery>().eq(MfaRecovery::getUserId, userId)
                .eq(MfaRecovery::getCodeHash, recoveryHash(userId, c)).isNull(MfaRecovery::getUsedAt).isNull(MfaRecovery::getRevokedAt));
        return r != null && recoveries.use(r.getId()) == 1 ? Check.RECOVERY : Check.BAD;
    }

    // ------------------------------------------------------------------ 启用、换绑、恢复码

    /** 开始绑定（或换绑）：须再次输入登录口令；生成新密钥暂存 10 分钟，用认证器扫码后输入动态码确认。 */
    public Setup setup(String password) {
        SessionUser su = CurrentUser.get();
        User u = users.selectById(su.userId());
        if (password == null || !crypto.verifyPassword(password, u.getPasswordHash())) {
            audit.record("MFA_SETUP", MODULE, "USER", String.valueOf(u.getId()), null, false, "bad password");
            throw new BizException("auth.mfa.passwordWrong");
        }
        String secret = Totp.newSecret();
        redis.opsForValue().set(PENDING + u.getId(), crypto.encrypt(secret), Duration.ofMinutes(10));
        String issuer = issuer();
        audit.record("MFA_SETUP", MODULE, "USER", String.valueOf(u.getId()), null, true, null);
        return new Setup(secret, Totp.uri(issuer, u.getUsername(), secret), u.getUsername(), issuer);
    }

    /** 确认绑定：动态码正确才保存密钥，同时生成新的恢复码（只显示这一次）。 */
    @Transactional
    public RecoveryCodes enable(String code) {
        SessionUser su = CurrentUser.get();
        String enc = redis.opsForValue().get(PENDING + su.userId());
        if (enc == null) throw new BizException("auth.mfa.setupExpired");
        String secret = crypto.decrypt(enc);
        long step = Totp.match(secret, code, Totp.nowStep(), WINDOW);
        if (step < 0) {
            audit.record("MFA_ENABLE", MODULE, "USER", String.valueOf(su.userId()), null, false, "bad code");
            throw new BizException("auth.mfa.badCode");
        }
        UserMfa m = mfas.selectById(su.userId());
        boolean fresh = m == null;
        if (fresh) { m = new UserMfa(); m.setUserId(su.userId()); m.setCreatedAt(LocalDateTime.now()); }
        m.setSecretEnc(crypto.encrypt(secret));
        m.setEnabledAt(LocalDateTime.now());
        m.setLastStep(step);
        m.setUpdatedAt(LocalDateTime.now());
        if (fresh) mfas.insert(m); else mfas.updateById(m);
        redis.delete(PENDING + su.userId());
        List<String> codes = newRecoveryCodes(su.userId());
        if (su.mustEnrollMfa()) sessions.save(CurrentUser.token(), su.withMfaEnrolled());
        audit.record("MFA_ENABLE", MODULE, "USER", String.valueOf(su.userId()), fresh ? "enable" : "rebind", true, null);
        return new RecoveryCodes(codes);
    }

    /** 重新生成恢复码：须输入当前动态码，旧恢复码全部作废。 */
    @Transactional
    public RecoveryCodes regenerate(String code) {
        SessionUser su = CurrentUser.get();
        if (!enabled(su.userId())) throw new BizException("auth.mfa.notEnabled");
        String c = code == null ? "" : code.replaceAll("\\s", "");
        if (!c.matches("\\d{6}") || verify(su.userId(), c) != Check.TOTP) {
            audit.record("MFA_RECOVERY_REGEN", MODULE, "USER", String.valueOf(su.userId()), null, false, "bad code");
            throw new BizException("auth.mfa.badCode");
        }
        List<String> codes = newRecoveryCodes(su.userId());
        audit.record("MFA_RECOVERY_REGEN", MODULE, "USER", String.valueOf(su.userId()), null, true, null);
        return new RecoveryCodes(codes);
    }

    /** 安全管理员重置（手机丢失且恢复码用完）：清除密钥、作废恢复码、踢下线；下次登录须重新绑定。不能重置自己的。 */
    @Transactional
    public void reset(Long userId) {
        SessionUser op = CurrentUser.get();
        if (op.userId().equals(userId)) throw new BizException(HttpStatus.FORBIDDEN, "auth.mfa.resetSelf");
        if (users.selectById(userId) == null) throw BizException.notFound("user");
        UserMfa m = mfas.selectById(userId);
        if (m != null) {
            m.setSecretEnc(null);
            m.setEnabledAt(null);
            m.setResetAt(LocalDateTime.now());
            m.setResetBy(op.userId());
            m.setUpdatedAt(LocalDateTime.now());
            mfas.updateById(m);
        }
        recoveries.revokeAll(userId);
        sessions.removeAllForUser(userId);
    }

    /** 演示环境：给演示三员账号绑定公开的演示密钥（只在 his.demo.enabled 时由演示数据初始化调用；已绑定的不覆盖）。 */
    @Transactional
    public boolean enrollDemo(Long userId, String secret) {
        UserMfa m = mfas.selectById(userId);
        if (m != null && m.getSecretEnc() != null) return false;
        boolean fresh = m == null;
        if (fresh) { m = new UserMfa(); m.setUserId(userId); m.setCreatedAt(LocalDateTime.now()); }
        m.setSecretEnc(crypto.encrypt(secret));
        m.setEnabledAt(LocalDateTime.now());
        m.setLastStep(null);
        m.setUpdatedAt(LocalDateTime.now());
        if (fresh) mfas.insert(m); else mfas.updateById(m);
        return true;
    }

    private List<String> newRecoveryCodes(Long userId) {
        recoveries.revokeAll(userId);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < RECOVERY_COUNT; i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < 10; k++) sb.append(RC_ALPHABET.charAt(RANDOM.nextInt(RC_ALPHABET.length())));
            String c = sb.toString();
            MfaRecovery r = new MfaRecovery();
            r.setUserId(userId);
            r.setCodeHash(recoveryHash(userId, c));
            r.setCreatedAt(LocalDateTime.now());
            recoveries.insert(r);
            out.add(c.substring(0, 5) + "-" + c.substring(5));
        }
        return out;
    }

    private String recoveryHash(Long userId, String normalized) {
        return crypto.mac("MFA-RC|" + userId + "|" + normalized);
    }

    private String issuer() {
        var inst = institution.get();
        String n = inst == null ? null : (inst.getShortName() != null && !inst.getShortName().isBlank() ? inst.getShortName() : inst.getName());
        return n == null || n.isBlank() ? "HIS" : "HIS-" + n;
    }
}

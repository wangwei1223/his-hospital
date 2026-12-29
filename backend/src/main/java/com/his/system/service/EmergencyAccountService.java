package com.his.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.system.entity.Role;
import com.his.system.entity.User;
import com.his.system.mapper.GrantMapper;
import com.his.system.mapper.RoleMapper;
import com.his.system.mapper.UserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 应急服务器账号同步（EMG-01）：主系统导出拥有应急业务权限的角色和账号（口令只传加盐哈希），应急服务器按同样的 ID 写入。
 * 应急服务器上这些角色只保留应急业务权限；主系统已停用、或不再有应急权限的账号在应急服务器上停用。
 */
@Service
public class EmergencyAccountService {
    private static final Logger log = LoggerFactory.getLogger(EmergencyAccountService.class);

    public record RoleRow(Long id, Long orgId, String code, String name, String nameEn, List<String> perms) {}
    public record Account(Long id, Long orgId, String username, String passwordHash, String displayName, Long staffId, String status, String locale,
                          LocalDateTime pwdChangedAt, Integer mustChangePwd, List<Long> roleIds, List<Long> scopeDeptIds) {}
    public record Accounts(List<RoleRow> roles, List<Account> users) {}
    public record ApplyResult(int roles, int users, int disabled, List<String> skipped) {}

    private final UserMapper users;
    private final RoleMapper roles;
    private final GrantMapper grants;

    public EmergencyAccountService(UserMapper users, RoleMapper roles, GrantMapper grants) {
        this.users = users; this.roles = roles; this.grants = grants;
    }

    /** 主系统：导出拥有以 permPrefix 开头权限的业务角色及其账号。 */
    public Accounts export(String permPrefix) {
        List<RoleRow> rs = new ArrayList<>();
        Set<Long> roleIds = new LinkedHashSet<>();
        for (Role r : roles.selectList(new LambdaQueryWrapper<Role>().eq(Role::getRoleKind, Role.BUSINESS).eq(Role::getStatus, 1))) {
            List<String> perms = grants.selectRolePerms(r.getId()).stream().filter(p -> p.startsWith(permPrefix)).sorted().toList();
            if (perms.isEmpty()) continue;
            rs.add(new RoleRow(r.getId(), r.getOrgId(), r.getCode(), r.getName(), r.getNameEn(), perms));
            roleIds.add(r.getId());
        }
        Map<Long, List<Long>> byUser = new LinkedHashMap<>();
        for (Long rid : roleIds) for (Long uid : grants.selectUserIdsByRole(rid)) byUser.computeIfAbsent(uid, k -> new ArrayList<>()).add(rid);
        List<Account> as = new ArrayList<>();
        if (!byUser.isEmpty())
            for (User u : users.selectBatchIds(byUser.keySet()))
                as.add(new Account(u.getId(), u.getOrgId(), u.getUsername(), u.getPasswordHash(), u.getDisplayName(), u.getStaffId(), u.getStatus(),
                        u.getLocale(), u.getPwdChangedAt(), u.getMustChangePwd(), byUser.get(u.getId()), grants.selectUserScopes(u.getId())));
        as.sort(Comparator.comparing(Account::username));
        return new Accounts(rs, as);
    }

    /** 应急服务器：写入角色与账号。同名但 ID 不同的本地账号不覆盖（跳过并记日志）。 */
    @Transactional
    public ApplyResult apply(Accounts a, String permPrefix) {
        Set<Long> syncedRoles = new HashSet<>();
        for (RoleRow r : a.roles()) {
            Role x = roles.selectById(r.id());
            if (x == null) {
                Role dup = roles.selectOne(new LambdaQueryWrapper<Role>().eq(Role::getCode, r.code()));
                if (dup != null) { log.warn("Emergency sync: role code {} exists locally with another id, skipped", r.code()); continue; }
                x = new Role();
                x.setId(r.id()); x.setOrgId(r.orgId()); x.setCode(r.code()); x.setRoleKind(Role.BUSINESS); x.setBuiltin(0); x.setStatus(1);
                x.setName(r.name()); x.setNameEn(r.nameEn());
                roles.insert(x);
            } else {
                if (!Role.BUSINESS.equals(x.getRoleKind())) continue;   // 三员角色不受同步影响
                x.setName(r.name()); x.setNameEn(r.nameEn()); x.setStatus(1);
                roles.updateById(x);
            }
            grants.deleteRolePerms(r.id());
            for (String p : r.perms()) if (p.startsWith(permPrefix)) grants.insertRolePerm(r.id(), p);
            syncedRoles.add(r.id());
        }
        List<String> skipped = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Account s : a.users()) {
            User u = users.selectById(s.id());
            User dup = users.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, s.username()));
            if (dup != null && !dup.getId().equals(s.id())) { skipped.add(s.username()); continue; }
            boolean isNew = u == null;
            if (isNew) { u = new User(); u.setId(s.id()); u.setOrgId(s.orgId()); u.setUsername(s.username()); u.setFailCount(0); }
            u.setPasswordHash(s.passwordHash()); u.setDisplayName(s.displayName()); u.setStaffId(s.staffId());
            u.setStatus(User.DISABLED.equals(s.status()) ? User.DISABLED : User.ACTIVE);
            u.setLockedUntil(null); u.setFailCount(0);
            u.setLocale(s.locale()); u.setPwdChangedAt(s.pwdChangedAt()); u.setMustChangePwd(s.mustChangePwd());
            if (isNew) users.insert(u); else users.updateById(u);
            grants.deleteUserRoles(s.id());
            for (Long rid : s.roleIds()) if (syncedRoles.contains(rid)) grants.insertUserRole(s.id(), rid);
            grants.deleteUserScopes(s.id());
            for (Long d : s.scopeDeptIds()) grants.insertUserScope(s.id(), d);
            seen.add(s.id());
        }
        // 本地还有应急权限、但主系统已不再下发的账号：停用
        int disabled = 0;
        Set<Long> holders = new HashSet<>();
        for (Role r : roles.selectList(null))
            if (grants.selectRolePerms(r.getId()).stream().anyMatch(p -> p.startsWith(permPrefix))) holders.addAll(grants.selectUserIdsByRole(r.getId()));
        holders.removeAll(seen);
        for (Long uid : holders) {
            User u = users.selectById(uid);
            if (u != null && !User.DISABLED.equals(u.getStatus())) { u.setStatus(User.DISABLED); users.updateById(u); disabled++; }
        }
        if (!skipped.isEmpty()) log.warn("Emergency sync: usernames exist locally with another id, skipped: {}", skipped);
        return new ApplyResult(syncedRoles.size(), seen.size(), disabled, skipped);
    }
}

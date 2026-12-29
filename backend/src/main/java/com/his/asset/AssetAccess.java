package com.his.asset;

import com.his.common.exception.BizException;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/**
 * 设备资产的部门范围。设备科一侧（asset:*）管理全院设备，不受数据范围限制；
 * 科室一侧（material:asset*）只能操作数据范围内科室的设备（未限定范围的用户不限）。
 * 任何启用的部门都可以使用设备；未领用设备的折旧计入参数 eqp.manageDept 指定的设备管理部门。
 */
@Component
public class AssetAccess {
    private final DeptService depts;
    private final ParamService params;

    public AssetAccess(DeptService depts, ParamService params) { this.depts = depts; this.params = params; }

    public static boolean en() { return "en".equals(LocaleContextHolder.getLocale().getLanguage()); }

    public boolean allowed(Long deptId) {
        SessionUser u = CurrentUser.getOrNull();
        if (u == null || u.scopeDeptIds() == null || u.scopeDeptIds().isEmpty()) return true;
        return deptId != null && u.scopeDeptIds().contains(deptId);
    }

    /** 科室一侧列表过滤：未限定数据范围返回 null（不限），否则返回范围内的部门 id。 */
    public java.util.Collection<Long> scopeOrNull() {
        SessionUser u = CurrentUser.getOrNull();
        if (u == null || u.scopeDeptIds() == null || u.scopeDeptIds().isEmpty()) return null;
        return u.scopeDeptIds();
    }

    /** 全部启用的部门（领用 / 调拨选科室、筛选用）。 */
    public List<Dept> allDepts() {
        return depts.list(null, true).stream().sorted(Comparator.comparing(Dept::getCode)).toList();
    }

    /** 科室一侧：当前用户数据范围内的启用部门。 */
    public List<Dept> myDepts() { return allDepts().stream().filter(d -> allowed(d.getId())).toList(); }

    /** 校验是启用的部门。 */
    public Dept requireDept(Long deptId) {
        if (deptId == null) throw new BizException("asset.deptRequired");
        Dept d = depts.get(deptId);
        if (!Integer.valueOf(1).equals(d.getStatus())) throw new BizException("asset.deptDisabled", d.getName());
        return d;
    }

    /** 科室一侧：部门必须在数据范围内。 */
    public Dept requireMine(Long deptId) {
        Dept d = requireDept(deptId);
        if (!allowed(deptId)) throw new BizException(HttpStatus.FORBIDDEN, "asset.noAccess");
        return d;
    }

    /** 设备管理部门（参数 eqp.manageDept，部门编码）；未配置或不存在时为空。 */
    public Long manageDeptId() {
        String code = params.get("eqp.manageDept", "K0411");
        if (code == null || code.isBlank()) return null;
        Dept d = depts.findByCode(code.trim());
        return d == null ? null : d.getId();
    }

    /** 部门名称，英文界面优先用 name_en。 */
    public String deptLabel(Long deptId) {
        if (deptId == null) return null;
        try {
            Dept d = depts.get(deptId);
            return en() && d.getNameEn() != null && !d.getNameEn().isBlank() ? d.getNameEn() : d.getName();
        } catch (BizException e) { return null; }
    }

    static String trim(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        return t.length() > max ? t.substring(0, max) : t;
    }
}

package com.his.store;

import org.springframework.context.i18n.LocaleContextHolder;
import com.his.common.exception.BizException;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 库房范围：库房是 unit_type = WAREHOUSE 的部门；参数 sto.drugStores / sto.materialStores 决定库房管哪类物品
 * （同一库房可同时出现在两个参数里）。用户的数据范围包含该库房才能操作，未设范围的不限。
 */
@Component
public class StoreAccess {
    public static final String UNIT_TYPE = "WAREHOUSE";
    private final DeptService depts;
    private final ParamService params;

    public StoreAccess(DeptService depts, ParamService params) { this.depts = depts; this.params = params; }

    public record StoreVO(Long id, String code, String name, String nameEn, List<String> kinds) {}

    private Set<String> codes(String key, String def) {
        return Arrays.stream(params.get(key, def).split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    public List<String> kinds(Dept d) {
        List<String> k = new java.util.ArrayList<>();
        if (codes("sto.drugStores", "K0410").contains(d.getCode())) k.add(StoreEntities.DRUG);
        if (codes("sto.materialStores", "K0411").contains(d.getCode())) k.add(StoreEntities.MATERIAL);
        return k;
    }

    /** 当前用户能操作的库房（未配置物品类别的库房不列出）。 */
    public List<StoreVO> mine() {
        return depts.list(UNIT_TYPE, true).stream().filter(d -> allowed(d.getId()))
                .map(d -> new StoreVO(d.getId(), d.getCode(), d.getName(), d.getNameEn(), kinds(d)))
                .filter(s -> !s.kinds().isEmpty()).toList();
    }

    /** 所有启用的药品库房（药房请领时选择，不受用户数据范围限制）。 */
    public List<StoreVO> drugStores() {
        return depts.list(UNIT_TYPE, true).stream().map(d -> new StoreVO(d.getId(), d.getCode(), d.getName(), d.getNameEn(), kinds(d)))
                .filter(s -> s.kinds().contains(StoreEntities.DRUG)).toList();
    }

    /** 所有启用的耗材库房（科室申领时选择，不受用户数据范围限制）。 */
    public List<StoreVO> materialStores() {
        return depts.list(UNIT_TYPE, true).stream().map(d -> new StoreVO(d.getId(), d.getCode(), d.getName(), d.getNameEn(), kinds(d)))
                .filter(s -> s.kinds().contains(StoreEntities.MATERIAL)).toList();
    }

    /** 校验是启用的耗材库房（不校验数据范围）。 */
    public Dept requireMaterialStore(Long storeId) {
        if (storeId == null) throw new BizException("store.selectStore");
        Dept d = depts.get(storeId);
        if (!UNIT_TYPE.equals(d.getUnitType()) || !Integer.valueOf(1).equals(d.getStatus()) || !kinds(d).contains(StoreEntities.MATERIAL))
            throw new BizException("store.kindNotAllowed", d.getName());
        return d;
    }

    /** 可以领用耗材的部门类型：临床科室、病区、医技科室。 */
    public static final Set<String> CONSUMER_TYPES = Set.of("DEPT", "WARD", "EXEC");

    /** 当前用户可以代表其申领 / 签收 / 退库的科室（数据范围内的领用部门；未限定范围时为全部）。 */
    public List<Dept> consumers() {
        return depts.list(null, true).stream().filter(d -> CONSUMER_TYPES.contains(d.getUnitType()) && allowed(d.getId()))
                .sorted(java.util.Comparator.comparing(Dept::getCode)).toList();
    }

    /** 全部启用的领用部门（库房一侧选收货科室、统计筛选用，不受数据范围限制）。 */
    public List<Dept> allConsumers() {
        return depts.list(null, true).stream().filter(d -> CONSUMER_TYPES.contains(d.getUnitType()))
                .sorted(java.util.Comparator.comparing(Dept::getCode)).toList();
    }

    /** 校验是启用的领用部门（checkScope：科室一侧还要在当前用户的数据范围内）。 */
    public Dept requireConsumer(Long deptId, boolean checkScope) {
        if (deptId == null) throw new BizException("store.targetDeptRequired");
        Dept d = depts.get(deptId);
        if (!CONSUMER_TYPES.contains(d.getUnitType()) || !Integer.valueOf(1).equals(d.getStatus())) throw new BizException("store.notConsumer", d.getName());
        if (checkScope && !allowed(deptId)) throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
        return d;
    }

    /** 校验是启用的药品库房（不校验数据范围）。 */
    public Dept requireDrugStore(Long storeId) {
        if (storeId == null) throw new BizException("store.selectStore");
        Dept d = depts.get(storeId);
        if (!UNIT_TYPE.equals(d.getUnitType()) || !Integer.valueOf(1).equals(d.getStatus()) || !kinds(d).contains(StoreEntities.DRUG))
            throw new BizException("store.kindNotAllowed", d.getName());
        return d;
    }

    public boolean allowed(Long storeId) {
        SessionUser u = CurrentUser.getOrNull();
        if (u == null || u.scopeDeptIds() == null || u.scopeDeptIds().isEmpty()) return true;
        return u.scopeDeptIds().contains(storeId);
    }

    /** 校验库房存在、有权操作，返回库房。 */
    public Dept require(Long storeId) {
        if (storeId == null) throw new BizException("store.selectStore");
        Dept d = depts.get(storeId);
        if (!UNIT_TYPE.equals(d.getUnitType())) throw new BizException("store.notStore", d.getName());
        if (!allowed(storeId)) throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
        return d;
    }

    /** 校验库房可以管理该类物品。 */
    public Dept require(Long storeId, String kind) {
        Dept d = require(storeId);
        if (!kinds(d).contains(kind)) throw new BizException("store.kindNotAllowed", d.getName());
        return d;
    }

    public String name(Long storeId) { return deptLabel(storeId); }

    /** 部门名称，英文界面优先用 name_en（未维护时回退中文名）。 */
    public String deptLabel(Long deptId) {
        if (deptId == null) return null;
        try {
            var d = depts.get(deptId);
            boolean en = "en".equals(LocaleContextHolder.getLocale().getLanguage());
            return en && d.getNameEn() != null && !d.getNameEn().isBlank() ? d.getNameEn() : d.getName();
        } catch (BizException e) { return null; }
    }
}

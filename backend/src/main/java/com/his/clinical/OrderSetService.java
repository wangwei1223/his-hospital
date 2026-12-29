package com.his.clinical;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.clinical.ClinicalEntities.OrderSet;
import com.his.common.exception.BizException;
import com.his.common.util.Pinyin;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 组套（OPD-07）：常用处方、中药方、检查检验组合。个人组套本人维护；科室、全院组套需要 opd:orderset:shared。
 * 内容为 JSON，结构由前端约定：西药为明细数组；中药为 {herbForm, herbDoses, decoction, herbFrequency, herbUsage, items}；申请为 [{itemCode, qty}]。
 */
@Service
public class OrderSetService {
    static final Set<String> KINDS = Set.of("WESTERN", "HERBAL", "REQUEST");
    static final List<String> SCOPES = List.of("PERSONAL", "DEPT", "HOSPITAL");
    private static final String SHARED_PERM = "opd:orderset:shared";

    private final ClinicalEntities.OrderSetMapper sets;
    private final StaffService staff;
    private final JsonMapper json;

    public OrderSetService(ClinicalEntities.OrderSetMapper sets, StaffService staff, JsonMapper json) {
        this.sets = sets; this.staff = staff; this.json = json;
    }

    public record OrderSetForm(String kind, String name, String nameEn, String scope, String content) {}
    public record OrderSetVO(Long id, String kind, String name, String nameEn, String scope, Long deptId, boolean editable, String content) {}

    /** 可用组套：本人 + 本科室 + 全院。 */
    public List<OrderSetVO> list(String kind, String keyword) {
        Staff me = me();
        SessionUser u = CurrentUser.get();
        String k = keyword == null ? null : keyword.trim();
        return sets.selectList(new LambdaQueryWrapper<OrderSet>().eq(OrderSet::getStatus, 1)
                        .eq(kind != null && !kind.isBlank(), OrderSet::getKind, kind)
                        .and(w -> w.eq(OrderSet::getScope, "HOSPITAL")
                                .or(x -> x.eq(OrderSet::getScope, "DEPT").eq(OrderSet::getDeptId, me.getDeptId()))
                                .or(x -> x.eq(OrderSet::getScope, "PERSONAL").eq(OrderSet::getOwnerId, me.getId())))
                        .and(k != null && !k.isEmpty(), w -> w.like(OrderSet::getName, k).or().like(OrderSet::getPinyin, k.toUpperCase())))
                .stream()
                .sorted(Comparator.comparingInt((OrderSet s) -> SCOPES.indexOf(s.getScope())).thenComparing(OrderSet::getName))
                .map(s -> vo(s, me, u)).toList();
    }

    public OrderSetVO save(Long id, OrderSetForm f) {
        Staff me = me();
        SessionUser u = CurrentUser.get();
        if (f.kind() == null || !KINDS.contains(f.kind())) throw new BizException("error.validation", "kind");
        if (f.scope() == null || !SCOPES.contains(f.scope())) throw new BizException("error.validation", "scope");
        if (f.name() == null || f.name().isBlank() || f.name().trim().length() > 100) throw new BizException("error.validation", "name");
        try {
            json.readTree(f.content());
        } catch (RuntimeException e) {
            throw new BizException("error.validation", "content");
        }
        OrderSet s = id == null ? new OrderSet() : get(id);
        if (id != null && !editable(s, me, u)) throw new BizException(HttpStatus.FORBIDDEN, "clinic.orderSetReadOnly");
        if (!"PERSONAL".equals(f.scope()) && !u.has(SHARED_PERM)) throw new BizException(HttpStatus.FORBIDDEN, "clinic.orderSetReadOnly");
        s.setKind(f.kind());
        s.setName(f.name().trim());
        s.setNameEn(f.nameEn() == null || f.nameEn().isBlank() ? null : f.nameEn().trim());
        s.setPinyin(Pinyin.initials(s.getName()));
        s.setScope(f.scope());
        s.setOwnerId("PERSONAL".equals(f.scope()) ? me.getId() : null);
        s.setDeptId("DEPT".equals(f.scope()) ? me.getDeptId() : null);
        s.setContent(f.content());
        if (id == null) { s.setStatus(1); sets.insert(s); }
        else if (sets.updateById(s) != 1) throw new BizException("error.concurrentUpdate");
        return vo(get(s.getId()), me, u);
    }

    public void delete(Long id) {
        OrderSet s = get(id);
        if (!editable(s, me(), CurrentUser.get())) throw new BizException(HttpStatus.FORBIDDEN, "clinic.orderSetReadOnly");
        sets.deleteById(id);
    }

    private OrderSet get(Long id) {
        OrderSet s = sets.selectById(id);
        if (s == null) throw BizException.notFound("orderSet");
        return s;
    }

    private static boolean editable(OrderSet s, Staff me, SessionUser u) {
        return switch (s.getScope()) {
            case "PERSONAL" -> me.getId().equals(s.getOwnerId());
            case "DEPT" -> u.has(SHARED_PERM) && me.getDeptId().equals(s.getDeptId());
            default -> u.has(SHARED_PERM);
        };
    }

    private static OrderSetVO vo(OrderSet s, Staff me, SessionUser u) {
        return new OrderSetVO(s.getId(), s.getKind(), s.getName(), s.getNameEn(), s.getScope(), s.getDeptId(), editable(s, me, u), s.getContent());
    }

    private Staff me() {
        Long sid = CurrentUser.get().staffId();
        if (sid == null) throw new BizException(HttpStatus.FORBIDDEN, "opd.notDoctor");
        return staff.get(sid);
    }
}

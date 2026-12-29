package com.his.ops;

import com.his.common.i18n.Messages;
import com.his.dict.DictItem;
import com.his.dict.DictService;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.Staff;
import com.his.org.StaffService;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 报表用的名称：科室、人员、收费类别（字典 FEE_CATEGORY）、固定枚举（消息文案）。科室和字典缓存 60 秒。 */
@Component
public class OpsNames {
    private static final long TTL_MS = 60_000;
    private final DeptService depts;
    private final StaffService staff;
    private final DictService dict;
    private final Messages messages;
    private volatile Map<Long, Dept> deptMap = Map.of();
    private volatile long deptAt;
    private volatile Map<String, DictItem> feeMap = Map.of();
    private volatile List<String> feeSeq = List.of();
    private volatile long feeAt;
    private final Map<Long, Staff> staffMap = new ConcurrentHashMap<>();

    public OpsNames(DeptService depts, StaffService staff, DictService dict, Messages messages) {
        this.depts = depts; this.staff = staff; this.dict = dict; this.messages = messages;
    }

    public static boolean en() { return "en".equals(LocaleContextHolder.getLocale().getLanguage()); }

    /** 按当前语言取名称。 */
    public static String pick(String name, String nameEn) { return en() && nameEn != null && !nameEn.isBlank() ? nameEn : name; }

    public void loadDepts() {
        if (System.currentTimeMillis() - deptAt < TTL_MS) return;
        Map<Long, Dept> m = new HashMap<>();
        depts.list(null, false).forEach(d -> m.put(d.getId(), d));
        deptMap = m;
        deptAt = System.currentTimeMillis();
    }

    public String deptName(Long id) {
        if (id == null) return messages.get("ops.none");
        loadDepts();
        Dept d = deptMap.get(id);
        return d == null ? String.valueOf(id) : d.getName();
    }

    public String deptNameEn(Long id) {
        if (id == null) return null;
        Dept d = deptMap.get(id);
        return d == null ? null : d.getNameEn();
    }

    public Dept dept(Long id) { loadDepts(); return id == null ? null : deptMap.get(id); }

    public Collection<Dept> allDepts() { loadDepts(); return deptMap.values(); }

    /** 核算单元类别（取科室的科室类别）。 */
    public static final List<String> CLASSES = List.of("CLINICAL", "MEDTECH", "LOGISTICS", "ADMIN");

    /** 核算单元：病区并入所属科室（成本、绩效共用）。 */
    public Long unit(Long deptId) {
        if (deptId == null) return null;
        Dept d = dept(deptId);
        if (d != null && "WARD".equals(d.getUnitType()) && d.getParentId() != null && dept(d.getParentId()) != null) return d.getParentId();
        return deptId;
    }

    /** 核算单元类别；未设置或不认识的按行政。 */
    public String unitClass(Long unitId) {
        Dept d = dept(unitId);
        String c = d == null ? null : d.getDeptCategory();
        return c != null && CLASSES.contains(c) ? c : "ADMIN";
    }

    public void loadStaff(Collection<Long> ids) {
        List<Long> miss = ids.stream().filter(i -> !staffMap.containsKey(i)).distinct().toList();
        if (!miss.isEmpty()) staffMap.putAll(staff.byIds(miss));
        if (staffMap.size() > 5000) staffMap.clear();
    }

    public String staffName(Long id) {
        if (id == null) return messages.get("ops.none");
        Staff s = staffMap.get(id);
        if (s == null) { loadStaff(List.of(id)); s = staffMap.get(id); }
        return s == null ? String.valueOf(id) : s.getName();
    }

    public String staffNameEn(Long id) {
        Staff s = id == null ? null : staffMap.get(id);
        return s == null ? null : s.getNameEn();
    }

    private void loadFees() {
        if (System.currentTimeMillis() - feeAt < TTL_MS) return;
        Map<String, DictItem> m = new LinkedHashMap<>();
        for (DictItem i : dict.items("FEE_CATEGORY", false)) m.put(i.getItemCode(), i);
        feeMap = m;
        feeSeq = new ArrayList<>(m.keySet());
        feeAt = System.currentTimeMillis();
    }

    /** 收费类别名称；没有收费类别的费用按项目类型（DRUG / MATERIAL / CHARGE）显示。 */
    public String feeName(String code) {
        if (code == null) return messages.get("ops.none");
        loadFees();
        DictItem i = feeMap.get(code);
        return i != null ? i.getName() : messages.get("ops.itemType." + code);
    }

    public String feeNameEn(String code) {
        loadFees();
        DictItem i = code == null ? null : feeMap.get(code);
        return i == null ? null : i.getNameEn();
    }

    /** 收费类别按字典顺序排列，字典里没有的排最后。 */
    public List<String> feeOrder(Collection<String> codes) {
        loadFees();
        List<String> out = new ArrayList<>(codes);
        out.sort(Comparator.comparingInt((String c) -> { int i = c == null ? -1 : feeSeq.indexOf(c); return i < 0 ? Integer.MAX_VALUE : i; })
                .thenComparing(c -> c == null ? "" : c));
        return out;
    }

    public String label(String key, Object... args) { return messages.get(key, args); }
}

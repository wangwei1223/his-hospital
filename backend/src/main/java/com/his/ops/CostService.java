package com.his.ops;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.asset.DepreciationService;
import com.his.billing.BillingStatsService;
import com.his.billing.BillingStatsService.IncomeRow;
import com.his.common.exception.BizException;
import com.his.ops.CostEntities.*;
import static com.his.ops.CostEntities.*;
import com.his.org.Dept;
import com.his.org.StaffService;
import com.his.pharmacy.PharmacyCostService;
import com.his.security.CurrentUser;
import com.his.store.StoreCostService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/**
 * 成本核算（OPS-02）：按月归集科室直接成本，三级分摊得到临床科室全成本。
 * <ul>
 *   <li>成本项目：人员经费、卫生材料费、药品费、固定资产折旧、无形资产摊销、提取医疗风险基金、其他运行费用。</li>
 *   <li>自动取数（重新计算时覆盖）：药品费 = 药房发药 − 退药（批次进价，门诊计开单科室、住院计病区）+ 药房盘点损益 + 药库报损；
 *       卫生材料费 = 科室领用 − 退库 + 物资库报损；固定资产折旧 = 设备折旧（需先在设备资产中计提当月折旧）。</li>
 *   <li>手工录入：人员经费等其余项目，也可对自动项目做调整（正负均可）。</li>
 *   <li>核算单元：病区并入所属科室；单元类别取科室的“科室类别”（临床 / 医技 / 后勤 / 行政）。</li>
 *   <li>三级分摊（逐项目按比例）：行政 → 后勤、医技、临床（按在职人数）；后勤 → 医技、临床（按收入：医技按执行收入，临床按自身执行的开单收入）；
 *       医技 → 临床（按该医技科室执行、临床科室开单的收入）。分摊依据为 0 时依次退回按收入、按人数；仍无接收科室的列为未分摊。</li>
 *   <li>锁定后不能重新计算或修改手工项；解锁需填写原因（记审计）。</li>
 * </ul>
 */
@Service
public class CostService {
    public static final List<String> CATEGORIES = List.of("PERSONNEL", "MATERIAL", "DRUG", "DEPRECIATION", "AMORTIZATION", "RISK", "OTHER");
    public static final Set<String> AUTO_CATEGORIES = Set.of("MATERIAL", "DRUG", "DEPRECIATION");
    public static final List<String> CLASSES = OpsNames.CLASSES;
    private static final int N = CATEGORIES.size();
    private static final BigDecimal Z = BigDecimal.ZERO.setScale(2);
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");

    public record ManualForm(String period, Long deptId, String category, BigDecimal amount, String remark) {}
    public record ItemVO(Long id, Long deptId, String deptName, String deptNameEn, String category, String source, BigDecimal amount, String remark,
                         LocalDateTime updatedAt) {}
    public record PeriodVO(String period, String status, LocalDateTime calcAt, String calcName, LocalDateTime lockedAt, String lockedName, String remark) {}
    public record UnitLine(Long deptId, String name, String nameEn, List<String> merged, String cls, int headcount,
                           Map<String, BigDecimal> direct, BigDecimal directTotal,
                           BigDecimal fromAdmin, BigDecimal fromLogistics, BigDecimal fromMedtech,
                           Map<String, BigDecimal> full, BigDecimal fullTotal, BigDecimal allocatedOut,
                           BigDecimal revenue, BigDecimal balance, BigDecimal costRate) {}
    public record Report(String period, PeriodVO state, boolean depreciationMissing, List<String> categories, List<UnitLine> units,
                         Map<String, BigDecimal> directByCategory, BigDecimal directTotal, Map<String, BigDecimal> directByClass,
                         BigDecimal clinicalFullTotal, BigDecimal unallocated, BigDecimal clinicalRevenue, BigDecimal unattributedRevenue,
                         List<ItemVO> manual) {}
    public record DeptOption(Long id, String code, String name, String nameEn, String cls, String unitType) {}

    private final PeriodMapper periods;
    private final ItemMapper items;
    private final PharmacyCostService pharmacy;
    private final StoreCostService store;
    private final DepreciationService depreciation;
    private final BillingStatsService billing;
    private final StaffService staff;
    private final OpsNames names;


    private OpsIncome extraIncome;

    /** 并入已入账的应急收费（单元测试不注入时只取收费系统收入）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setExtraIncome(OpsIncome x) { this.extraIncome = x; }

    private java.util.List<com.his.billing.BillingStatsService.IncomeRow> income(java.time.LocalDate from, java.time.LocalDate to) {
        var rows = billing.income(from, to);
        return extraIncome == null ? rows : extraIncome.withEmergency(rows, from, to);
    }

    public CostService(PeriodMapper periods, ItemMapper items, PharmacyCostService pharmacy, StoreCostService store, DepreciationService depreciation,
                       BillingStatsService billing, StaffService staff, OpsNames names) {
        this.periods = periods; this.items = items; this.pharmacy = pharmacy; this.store = store; this.depreciation = depreciation;
        this.billing = billing; this.staff = staff; this.names = names;
    }

    // ================================================================ 期间与计算

    static String checkPeriod(String period) {
        if (period == null || !period.matches("\\d{4}-\\d{2}")) throw new BizException("ops.monthInvalid");
        YearMonth ym = FinanceReportService.parseMonth(period);
        if (ym.isAfter(YearMonth.now())) throw new BizException("ops.cost.future", period);
        return ym.toString();
    }

    private CostPeriod find(String period) {
        return periods.selectOne(new LambdaQueryWrapper<CostPeriod>().eq(CostPeriod::getPeriod, period));
    }

    private CostPeriod openPeriod(String period) {
        CostPeriod p = find(period);
        if (p == null) {
            p = new CostPeriod();
            p.setPeriod(period);
            p.setStatus(OPEN);
            periods.insert(p);
            return periods.selectById(p.getId());   // 先读后改：刚插入的对象没有 version
        }
        if (LOCKED.equals(p.getStatus())) throw new BizException("ops.cost.locked", period);
        return p;
    }

    private void save(CostPeriod p) {
        if (periods.updateById(p) == 0) throw new BizException("error.concurrentUpdate");
    }

    /** 自动取数：重新计算本期自动项目（药品、卫生材料、折旧），覆盖上次结果；手工项不变。 */
    @Transactional
    public Report calc(String period) {
        String pd = checkPeriod(period);
        CostPeriod p = openPeriod(pd);
        YearMonth ym = YearMonth.parse(pd);
        LocalDateTime f = ym.atDay(1).atStartOfDay(), t = ym.plusMonths(1).atDay(1).atStartOfDay();
        record Key(Long dept, String cat) {}
        Map<Key, BigDecimal> auto = new LinkedHashMap<>();
        for (PharmacyCostService.DeptCost c : pharmacy.drugCostByDept(f, t)) auto.merge(new Key(c.deptId(), "DRUG"), c.amount(), BigDecimal::add);
        for (StoreCostService.DeptCost c : store.costByDept(f, t))
            auto.merge(new Key(c.deptId(), "DRUG".equals(c.kind()) ? "DRUG" : "MATERIAL"), c.amount(), BigDecimal::add);
        for (DepreciationService.DeptAmount d : depreciation.byDept(pd))
            if (d.deptId() != null) auto.merge(new Key(d.deptId(), "DEPRECIATION"), d.amount(), BigDecimal::add);

        Map<Key, CostItem> old = new HashMap<>();
        for (CostItem i : items.selectList(new LambdaQueryWrapper<CostItem>().eq(CostItem::getPeriod, pd).eq(CostItem::getSource, AUTO)))
            old.put(new Key(i.getDeptId(), i.getCategory()), i);
        for (var e : auto.entrySet()) {
            BigDecimal amt = e.getValue().setScale(2, RoundingMode.HALF_UP);
            CostItem i = old.remove(e.getKey());
            if (amt.signum() == 0) { if (i != null) items.deleteById(i.getId()); continue; }
            if (i == null) {
                i = new CostItem();
                i.setPeriod(pd); i.setDeptId(e.getKey().dept()); i.setCategory(e.getKey().cat()); i.setSource(AUTO); i.setAmount(amt);
                items.insert(i);
            } else if (i.getAmount().compareTo(amt) != 0) {
                i.setAmount(amt);
                if (items.updateById(i) == 0) throw new BizException("error.concurrentUpdate");
            }
        }
        for (CostItem i : old.values()) items.deleteById(i.getId());
        p.setCalcAt(LocalDateTime.now());
        p.setCalcName(CurrentUser.get().displayName());
        save(p);
        return report(pd);
    }

    @Transactional
    public PeriodVO lock(String period) {
        String pd = checkPeriod(period);
        CostPeriod p = find(pd);
        if (p == null || p.getCalcAt() == null) throw new BizException("ops.cost.notCalculated", pd);
        if (LOCKED.equals(p.getStatus())) throw new BizException("ops.cost.locked", pd);
        p.setStatus(LOCKED);
        p.setLockedAt(LocalDateTime.now());
        p.setLockedName(CurrentUser.get().displayName());
        save(p);
        return vo(p);
    }

    @Transactional
    public PeriodVO unlock(String period, String reason) {
        String pd = checkPeriod(period);
        if (reason == null || reason.isBlank()) throw new BizException("ops.cost.reasonRequired");
        if (reason.length() > 200) throw new BizException("ops.cost.reasonTooLong");
        CostPeriod p = find(pd);
        if (p == null || !LOCKED.equals(p.getStatus())) throw new BizException("ops.cost.notLocked", pd);
        p.setStatus(OPEN);
        p.setLockedAt(null);
        p.setLockedName(null);
        p.setRemark(reason.trim());
        save(p);
        return vo(p);
    }

    // ================================================================ 手工项

    private void validate(ManualForm f) {
        if (f == null || f.deptId() == null) throw new BizException("ops.cost.deptRequired");
        if (names.dept(f.deptId()) == null) throw new BizException("ops.cost.deptInvalid");
        if (f.category() == null || !CATEGORIES.contains(f.category())) throw new BizException("ops.cost.categoryInvalid");
        if (f.amount() == null || f.amount().signum() == 0) throw new BizException("ops.cost.amountRequired");
        if (f.amount().scale() > 2 || f.amount().abs().compareTo(MAX_AMOUNT) > 0) throw new BizException("ops.cost.amountInvalid");
        if (f.remark() != null && f.remark().length() > 200) throw new BizException("ops.cost.remarkTooLong");
    }

    @Transactional
    public ItemVO addManual(ManualForm f) {
        validate(f);
        String pd = checkPeriod(f.period());
        openPeriod(pd);
        CostItem i = new CostItem();
        i.setPeriod(pd); i.setDeptId(f.deptId()); i.setCategory(f.category()); i.setSource(MANUAL);
        i.setAmount(f.amount().setScale(2, RoundingMode.HALF_UP)); i.setRemark(blank(f.remark()));
        items.insert(i);
        return itemVO(items.selectById(i.getId()));
    }

    private CostItem manual(Long id) {
        CostItem i = items.selectById(id);
        if (i == null || !MANUAL.equals(i.getSource())) throw new BizException("ops.cost.itemNotFound");
        openPeriod(i.getPeriod());
        return i;
    }

    @Transactional
    public ItemVO updateManual(Long id, ManualForm f) {
        validate(f);
        CostItem i = manual(id);
        i.setDeptId(f.deptId()); i.setCategory(f.category()); i.setAmount(f.amount().setScale(2, RoundingMode.HALF_UP)); i.setRemark(blank(f.remark()));
        if (items.updateById(i) == 0) throw new BizException("error.concurrentUpdate");
        return itemVO(items.selectById(id));
    }

    @Transactional
    public void deleteManual(Long id) {
        CostItem i = manual(id);
        items.deleteById(i.getId());
    }

    /** 复制上月（或指定月份）的手工项到本期；本期已有手工项时不允许。 */
    @Transactional
    public List<ItemVO> copyManual(String period, String from) {
        String pd = checkPeriod(period);
        String src = from == null || from.isBlank() ? YearMonth.parse(pd).minusMonths(1).toString() : checkPeriod(from);
        if (src.equals(pd)) throw new BizException("ops.cost.copySame");
        openPeriod(pd);
        if (items.selectCount(new LambdaQueryWrapper<CostItem>().eq(CostItem::getPeriod, pd).eq(CostItem::getSource, MANUAL)) > 0)
            throw new BizException("ops.cost.manualExists", pd);
        List<CostItem> srcItems = items.selectList(new LambdaQueryWrapper<CostItem>().eq(CostItem::getPeriod, src).eq(CostItem::getSource, MANUAL)
                .orderByAsc(CostItem::getCreatedAt));
        if (srcItems.isEmpty()) throw new BizException("ops.cost.copyEmpty", src);
        List<ItemVO> out = new ArrayList<>();
        for (CostItem s : srcItems) {
            if (names.dept(s.getDeptId()) == null) continue;
            CostItem i = new CostItem();
            i.setPeriod(pd); i.setDeptId(s.getDeptId()); i.setCategory(s.getCategory()); i.setSource(MANUAL); i.setAmount(s.getAmount()); i.setRemark(s.getRemark());
            items.insert(i);
            out.add(itemVO(i));
        }
        return out;
    }

    // ================================================================ 报表

    private Long unit(Long deptId) { return names.unit(deptId); }

    private String cls(Long unitId) { return names.unitClass(unitId); }

    public List<DeptOption> deptOptions() {
        return names.allDepts().stream().filter(d -> d.getStatus() == null || d.getStatus() == 1)
                .sorted(Comparator.comparing((Dept d) -> CLASSES.indexOf(cls(d.getId()))).thenComparing(d -> d.getSortNo() == null ? 0 : d.getSortNo())
                        .thenComparing(Dept::getCode))
                .map(d -> new DeptOption(d.getId(), d.getCode(), d.getName(), d.getNameEn(), cls(d.getId()), d.getUnitType())).toList();
    }

    public Report report(String period) {
        String pd = checkPeriod(period);
        CostPeriod p = find(pd);
        YearMonth ym = YearMonth.parse(pd);
        List<CostItem> all = items.selectList(new LambdaQueryWrapper<CostItem>().eq(CostItem::getPeriod, pd));

        // ---- 直接成本
        Map<Long, BigDecimal[]> direct = new LinkedHashMap<>();
        Map<Long, Set<Long>> merged = new HashMap<>();
        for (CostItem i : all) {
            Long u = unit(i.getDeptId());
            vec(direct, u)[CATEGORIES.indexOf(i.getCategory())] = vec(direct, u)[CATEGORIES.indexOf(i.getCategory())].add(i.getAmount());
            if (!u.equals(i.getDeptId())) merged.computeIfAbsent(u, x -> new TreeSet<>()).add(i.getDeptId());
        }
        // ---- 分摊依据：人数、收入
        Map<Long, Integer> heads = new HashMap<>();
        staff.activeCountByDept().forEach((d, n) -> heads.merge(unit(d), n, Integer::sum));
        Map<Long, BigDecimal> orderRev = new HashMap<>(), execRev = new HashMap<>(), ownRev = new HashMap<>();
        Map<Long, Map<Long, BigDecimal>> pair = new HashMap<>();
        BigDecimal unattributed = Z;
        for (IncomeRow r : income(ym.atDay(1), ym.atEndOfMonth())) {
            BigDecimal net = r.amount().subtract(r.discount());
            Long o = unit(r.orderDeptId()), x = unit(r.execDeptId());
            if (o == null || !"CLINICAL".equals(cls(o))) unattributed = unattributed.add(net);
            if (o != null) orderRev.merge(o, net, BigDecimal::add);
            if (x != null) execRev.merge(x, net, BigDecimal::add);
            boolean medtechExec = x != null && "MEDTECH".equals(cls(x));
            if (o != null && !medtechExec) ownRev.merge(o, net, BigDecimal::add);
            if (o != null && medtechExec) pair.computeIfAbsent(x, k -> new HashMap<>()).merge(o, net, BigDecimal::add);
        }
        // 单元：有成本、有人员或有收入的科室
        Set<Long> units = new LinkedHashSet<>(direct.keySet());
        heads.keySet().stream().filter(Objects::nonNull).forEach(units::add);
        orderRev.keySet().forEach(units::add);
        execRev.keySet().forEach(units::add);
        units.removeIf(u -> u == null || names.dept(u) == null && !direct.containsKey(u));
        Map<String, List<Long>> byClass = new LinkedHashMap<>();
        CLASSES.forEach(c -> byClass.put(c, new ArrayList<>()));
        for (Long u : units) byClass.get(cls(u)).add(u);

        // ---- 三级分摊
        Map<Long, BigDecimal[]> total = new HashMap<>();          // 直接 + 已接收
        for (Long u : units) total.put(u, Arrays.copyOf(direct.getOrDefault(u, zeros()), N));
        Map<Long, BigDecimal> fromAdmin = new HashMap<>(), fromLog = new HashMap<>(), fromMed = new HashMap<>(), out = new HashMap<>();
        BigDecimal[] unalloc = zeros();
        List<Long> admin = byClass.get("ADMIN"), logi = byClass.get("LOGISTICS"), med = byClass.get("MEDTECH"), clin = byClass.get("CLINICAL");
        List<Long> stage1 = concat(logi, med, clin), stage2 = concat(med, clin);
        for (Long a : admin)
            unalloc = add(unalloc, spread(a, total, weights(stage1, u -> num(heads.get(u))), stage1, heads, ownRev, execRev, fromAdmin, out));
        for (Long l : logi)
            unalloc = add(unalloc, spread(l, total, weights(stage2, u -> "MEDTECH".equals(cls(u)) ? execRev.get(u) : ownRev.get(u)), stage2, heads, ownRev,
                    execRev, fromLog, out));
        for (Long m : med) {
            Map<Long, BigDecimal> pm = pair.getOrDefault(m, Map.of());
            unalloc = add(unalloc, spread(m, total, weights(clin, pm::get), clin, heads, ownRev, execRev, fromMed, out));
        }

        // ---- 输出
        List<UnitLine> lines = new ArrayList<>();
        Map<String, BigDecimal> byCat = new LinkedHashMap<>();
        CATEGORIES.forEach(c -> byCat.put(c, Z));
        Map<String, BigDecimal> byCls = new LinkedHashMap<>();
        CLASSES.forEach(c -> byCls.put(c, Z));
        BigDecimal clinFull = Z, clinRev = Z;
        List<Long> ordered = new ArrayList<>(units);
        ordered.sort(Comparator.comparing((Long u) -> CLASSES.indexOf(cls(u))).thenComparing(u -> sortNo(u)).thenComparing(u -> code(u)));
        for (Long u : ordered) {
            BigDecimal[] d = direct.getOrDefault(u, zeros());
            boolean clinical = "CLINICAL".equals(cls(u));
            BigDecimal[] full = clinical ? total.get(u) : zeros();
            BigDecimal dt = sum(d), ft = sum(full);
            for (int c = 0; c < N; c++) byCat.merge(CATEGORIES.get(c), d[c], BigDecimal::add);
            byCls.merge(cls(u), dt, BigDecimal::add);
            BigDecimal rev = clinical ? orderRev.getOrDefault(u, Z) : null;
            if (clinical) { clinFull = clinFull.add(ft); clinRev = clinRev.add(rev); }
            List<String> mergedNames = merged.getOrDefault(u, Set.of()).stream().map(names::deptName).toList();
            if (!clinical && dt.signum() == 0 && !heads.containsKey(u)) continue;
            lines.add(new UnitLine(u, names.deptName(u), names.deptNameEn(u), mergedNames, cls(u), heads.getOrDefault(u, 0), map(d), dt,
                    fromAdmin.getOrDefault(u, Z), fromLog.getOrDefault(u, Z), fromMed.getOrDefault(u, Z), clinical ? map(full) : null,
                    clinical ? ft : null, out.getOrDefault(u, Z), rev, clinical ? rev.subtract(ft) : null,
                    clinical && rev.signum() > 0 ? ft.divide(rev, 4, RoundingMode.HALF_UP) : null));
        }
        BigDecimal directTotal = byCat.values().stream().reduce(Z, BigDecimal::add);
        List<ItemVO> manual = all.stream().filter(i -> MANUAL.equals(i.getSource()))
                .sorted(Comparator.comparing((CostItem i) -> String.valueOf(names.deptName(i.getDeptId()))).thenComparing(i -> CATEGORIES.indexOf(i.getCategory())))
                .map(this::itemVO).toList();
        boolean depMissing = all.stream().noneMatch(i -> "DEPRECIATION".equals(i.getCategory()) && AUTO.equals(i.getSource()));
        return new Report(pd, p == null ? null : vo(p), depMissing, CATEGORIES, lines, byCat, directTotal, byCls, clinFull, sum(unalloc), clinRev,
                unattributed, manual);
    }

    /**
     * 把单元 src 的全部成本（直接 + 已接收）按 weights 分给 receivers；weights 为空时依次退回按收入、按人数。返回分不出去的金额。
     */
    private BigDecimal[] spread(Long src, Map<Long, BigDecimal[]> total, Map<Long, BigDecimal> weights, List<Long> receivers, Map<Long, Integer> heads,
                                Map<Long, BigDecimal> ownRev, Map<Long, BigDecimal> execRev, Map<Long, BigDecimal> received, Map<Long, BigDecimal> out) {
        BigDecimal[] v = total.get(src);
        if (sum(v).signum() == 0 && Arrays.stream(v).allMatch(x -> x.signum() == 0)) return zeros();
        Map<Long, BigDecimal> w = weights;
        if (w.isEmpty()) w = weights(receivers, u -> "MEDTECH".equals(cls(u)) ? execRev.get(u) : ownRev.get(u));
        if (w.isEmpty()) w = weights(receivers, u -> num(heads.get(u)));
        total.put(src, zeros());
        out.merge(src, sum(v), BigDecimal::add);
        if (w.isEmpty()) return v;
        for (int c = 0; c < N; c++) {
            Map<Long, BigDecimal> parts = split(v[c], w);
            for (var e : parts.entrySet()) {
                BigDecimal[] t = total.get(e.getKey());
                t[c] = t[c].add(e.getValue());
                received.merge(e.getKey(), e.getValue(), BigDecimal::add);
            }
        }
        return zeros();
    }

    /** 正权重（≤ 0 的不参与）。 */
    private static Map<Long, BigDecimal> weights(List<Long> receivers, java.util.function.Function<Long, BigDecimal> f) {
        Map<Long, BigDecimal> w = new LinkedHashMap<>();
        for (Long u : receivers) { BigDecimal x = f.apply(u); if (x != null && x.signum() > 0) w.put(u, x); }
        return w;
    }

    /** 按权重拆分金额（保留 2 位），尾差记在权重最大的一方，合计严格等于原金额。 */
    static Map<Long, BigDecimal> split(BigDecimal amount, Map<Long, BigDecimal> weights) {
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        if (amount.signum() == 0 || weights.isEmpty()) return out;
        BigDecimal w = weights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal rest = amount;
        Long big = null;
        for (var e : weights.entrySet()) {
            BigDecimal part = amount.multiply(e.getValue()).divide(w, 2, RoundingMode.HALF_UP);
            out.put(e.getKey(), part);
            rest = rest.subtract(part);
            if (big == null || e.getValue().compareTo(weights.get(big)) > 0) big = e.getKey();
        }
        out.merge(big, rest, BigDecimal::add);
        return out;
    }

    // ================================================================ 工具

    private ItemVO itemVO(CostItem i) {
        return new ItemVO(i.getId(), i.getDeptId(), names.deptName(i.getDeptId()), names.deptNameEn(i.getDeptId()), i.getCategory(), i.getSource(),
                i.getAmount(), i.getRemark(), i.getUpdatedAt());
    }

    private static PeriodVO vo(CostPeriod p) {
        return new PeriodVO(p.getPeriod(), p.getStatus(), p.getCalcAt(), p.getCalcName(), p.getLockedAt(), p.getLockedName(), p.getRemark());
    }

    private int sortNo(Long u) { Dept d = names.dept(u); return d == null || d.getSortNo() == null ? 0 : d.getSortNo(); }
    private String code(Long u) { Dept d = names.dept(u); return d == null ? String.valueOf(u) : d.getCode(); }
    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private static BigDecimal num(Integer n) { return n == null ? null : BigDecimal.valueOf(n); }
    private static BigDecimal[] zeros() { BigDecimal[] a = new BigDecimal[N]; Arrays.fill(a, Z); return a; }
    private static BigDecimal[] vec(Map<Long, BigDecimal[]> m, Long k) { return m.computeIfAbsent(k, x -> zeros()); }
    private static BigDecimal sum(BigDecimal[] a) { BigDecimal s = Z; for (BigDecimal x : a) s = s.add(x); return s; }
    private static BigDecimal[] add(BigDecimal[] a, BigDecimal[] b) { BigDecimal[] r = new BigDecimal[N]; for (int i = 0; i < N; i++) r[i] = a[i].add(b[i]); return r; }
    private static Map<String, BigDecimal> map(BigDecimal[] a) {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        for (int i = 0; i < N; i++) m.put(CATEGORIES.get(i), a[i]);
        return m;
    }
    @SafeVarargs
    private static List<Long> concat(List<Long>... ls) { List<Long> r = new ArrayList<>(); for (List<Long> l : ls) r.addAll(l); return r; }
}

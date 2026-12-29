package com.his.ops;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.BillingStatsService;
import com.his.billing.BillingStatsService.IncomeRow;
import com.his.common.exception.BizException;
import com.his.ipd.IpdStatsService;
import com.his.ipd.IpdStatsService.AdmissionRow;
import com.his.opd.OpdStatsService;
import com.his.opd.OpdStatsService.VisitRow;
import com.his.ops.PerfEntities.*;
import com.his.org.Dept;
import com.his.org.StaffService;
import com.his.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/**
 * 绩效（OPS-03）：规则可配置，按月根据工作量与收入生成绩效表。
 * <ul>
 *   <li>指标：门急诊人次、出院人次、占用床日、医疗服务收入（不含药品、卫生材料、检查检验）、医技工作量（检查、检验项次，按执行科室）、
 *       收支结余（取成本核算的临床科室结余，亏损按 0）。按《九项准则》，不提供与药品、耗材、检查、化验收入挂钩的指标。</li>
 *   <li>规则 = 指标 × 单价（元 / 单位）或比例（%）；作用于科室（病区并入所属科室）或医生；可按科室类别或指定科室限定。</li>
 *   <li>科室绩效 = Σ 科室规则金额 × 考核得分 % + 科室奖惩；个人绩效 = Σ 医生规则金额 + 个人奖惩；科室合计 = 科室绩效 + 本科室个人绩效。</li>
 *   <li>生成时保存快照（规则名称、单价随行保存），规则修改不影响已生成的期间；锁定后不能重新生成或调整。</li>
 * </ul>
 */
@Service
public class PerfService {
    public static final List<String> INDICATORS = List.of("OP_VISITS", "DISCHARGES", "BED_DAYS", "SERVICE_REVENUE", "MEDTECH_ITEMS", "SURPLUS");
    public static final Set<String> PERCENT = Set.of("SERVICE_REVENUE", "SURPLUS");
    public static final Set<String> DOCTOR_OK = Set.of("OP_VISITS", "DISCHARGES", "SERVICE_REVENUE");
    public static final List<String> TARGETS = List.of("DEPT", "DOCTOR");
    static final String OPEN = "OPEN", LOCKED = "LOCKED", SCORE = "SCORE", AMOUNT = "AMOUNT";
    private static final BigDecimal Z = BigDecimal.ZERO.setScale(2);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal MAX_UNIT = new BigDecimal("100000");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999.99");

    public record RuleForm(String code, String name, String nameEn, String indicator, String target, String deptClass, List<String> deptIds,
                           BigDecimal rate, Integer sortNo, Integer status, String remark) {}
    public record RuleVO(Long id, String code, String name, String nameEn, String indicator, String target, String deptClass, List<String> deptIds,
                         List<String> deptNames, BigDecimal rate, boolean percent, Integer sortNo, Integer status, String remark) {}
    public record AdjustForm(String period, Long deptId, Long staffId, BigDecimal value, String reason) {}
    public record ScoreForm(String period, Long deptId, BigDecimal score) {}
    public record AdjustVO(Long id, String kind, Long deptId, String deptName, String deptNameEn, Long staffId, String staffName, String staffNameEn,
                           BigDecimal value, String reason, LocalDateTime updatedAt) {}
    public record PeriodVO(String period, String status, LocalDateTime calcAt, String calcName, LocalDateTime lockedAt, String lockedName, String remark) {}
    public record Col(Long ruleId, String code, String name, String nameEn, String indicator, String target, BigDecimal rate, boolean percent) {}
    public record Cell(BigDecimal base, BigDecimal amount) {}
    public record DeptRow(Long deptId, String name, String nameEn, String cls, Map<String, Cell> cells, BigDecimal subtotal, BigDecimal score,
                          BigDecimal scored, BigDecimal adjust, BigDecimal deptTotal, BigDecimal personal, BigDecimal total) {}
    public record StaffRow(Long staffId, String name, String nameEn, Long deptId, String deptName, String deptNameEn, Map<String, Cell> cells,
                           BigDecimal subtotal, BigDecimal adjust, BigDecimal total) {}
    public record StaffOption(Long id, String code, String name, String nameEn, Long deptId, String staffType) {}
    public record Sheet(String period, PeriodVO state, boolean costCalculated, boolean usesSurplus, List<Col> deptCols, List<Col> staffCols,
                        List<DeptRow> depts, List<StaffRow> staff, BigDecimal deptTotal, BigDecimal personalTotal, BigDecimal total,
                        List<AdjustVO> adjusts) {}

    private final RuleMapper rules;
    private final PeriodMapper periods;
    private final LineMapper lines;
    private final AdjustMapper adjusts;
    private final OpdStatsService opd;
    private final IpdStatsService ipd;
    private final BillingStatsService billing;
    private final CostService cost;
    private final OpsNames names;
    private final StaffService staffService;
    private final Clock clock;


    private OpsIncome extraIncome;

    /** 并入已入账的应急收费（单元测试不注入时只取收费系统收入）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setExtraIncome(OpsIncome x) { this.extraIncome = x; }

    private java.util.List<com.his.billing.BillingStatsService.IncomeRow> income(java.time.LocalDate from, java.time.LocalDate to) {
        var rows = billing.income(from, to);
        return extraIncome == null ? rows : extraIncome.withEmergency(rows, from, to);
    }

    public PerfService(RuleMapper rules, PeriodMapper periods, LineMapper lines, AdjustMapper adjusts, OpdStatsService opd, IpdStatsService ipd,
                       BillingStatsService billing, CostService cost, OpsNames names, StaffService staffService, Optional<Clock> clock) {
        this.rules = rules; this.periods = periods; this.lines = lines; this.adjusts = adjusts; this.opd = opd; this.ipd = ipd; this.billing = billing;
        this.cost = cost; this.names = names; this.staffService = staffService; this.clock = clock.orElse(Clock.systemDefaultZone());
    }

    /** 奖惩录入用：在职人员（所在科室按核算单元）。 */
    public List<StaffOption> staffOptions() {
        return staffService.options(null, null).stream()
                .map(s -> new StaffOption(s.id(), s.code(), s.name(), s.nameEn(), names.unit(s.deptId()), s.staffType())).toList();
    }

    // ================================================================ 规则

    public List<RuleVO> rules() {
        return rules.selectList(new LambdaQueryWrapper<Rule>().orderByAsc(Rule::getSortNo).orderByAsc(Rule::getCode)).stream().map(this::ruleVO).toList();
    }

    @Transactional
    public RuleVO saveRule(Long id, RuleForm f) {
        if (f == null) throw new BizException("error.validation");
        String code = f.code() == null ? "" : f.code().trim();
        if (code.isEmpty() || code.length() > 20) throw new BizException("ops.perf.codeInvalid");
        String name = f.name() == null ? "" : f.name().trim();
        if (name.isEmpty() || name.length() > 50) throw new BizException("ops.perf.nameInvalid");
        if (f.nameEn() != null && f.nameEn().length() > 100) throw new BizException("ops.perf.nameInvalid");
        if (!INDICATORS.contains(f.indicator())) throw new BizException("ops.perf.indicatorInvalid");
        if (!TARGETS.contains(f.target())) throw new BizException("ops.perf.targetInvalid");
        if ("DOCTOR".equals(f.target()) && !DOCTOR_OK.contains(f.indicator())) throw new BizException("ops.perf.doctorNotSupported");
        String cls = f.deptClass() == null || f.deptClass().isBlank() ? null : f.deptClass();
        if (cls != null && !OpsNames.CLASSES.contains(cls)) throw new BizException("ops.perf.classInvalid");
        List<Long> ids = new ArrayList<>();
        for (String s : f.deptIds() == null ? List.<String>of() : f.deptIds()) {
            Long d;
            try { d = Long.valueOf(s); } catch (NumberFormatException e) { throw new BizException("ops.cost.deptInvalid"); }
            if (names.dept(d) == null) throw new BizException("ops.cost.deptInvalid");
            Long u = names.unit(d);
            if (!ids.contains(u)) ids.add(u);
        }
        String joined = ids.stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse(null);
        if (joined != null && joined.length() > 500) throw new BizException("ops.perf.tooManyDepts");
        BigDecimal rate = f.rate();
        boolean pct = PERCENT.contains(f.indicator());
        if (rate == null || rate.signum() < 0 || rate.scale() > 4 || rate.compareTo(pct ? HUNDRED : MAX_UNIT) > 0)
            throw new BizException(pct ? "ops.perf.pctInvalid" : "ops.perf.unitInvalid");
        if (f.remark() != null && f.remark().length() > 200) throw new BizException("ops.cost.remarkTooLong");
        Rule dup = rules.selectOne(new LambdaQueryWrapper<Rule>().eq(Rule::getCode, code));
        if (dup != null && !dup.getId().equals(id)) throw new BizException("ops.perf.codeExists", code);
        Rule r;
        if (id == null) r = new Rule();
        else {
            r = rules.selectById(id);
            if (r == null) throw new BizException("ops.perf.ruleNotFound");
        }
        r.setCode(code); r.setName(name); r.setNameEn(blank(f.nameEn())); r.setIndicator(f.indicator()); r.setTarget(f.target());
        r.setDeptClass(cls); r.setDeptIds(joined); r.setRate(rate.setScale(4, RoundingMode.HALF_UP));
        r.setSortNo(f.sortNo() == null ? 0 : f.sortNo()); r.setStatus(f.status() == null || f.status() == 1 ? 1 : 0); r.setRemark(blank(f.remark()));
        if (id == null) rules.insert(r);
        else if (rules.updateById(r) == 0) throw new BizException("error.concurrentUpdate");
        return ruleVO(rules.selectById(r.getId()));
    }

    // ================================================================ 期间

    private PerfPeriod find(String period) { return periods.selectOne(new LambdaQueryWrapper<PerfPeriod>().eq(PerfPeriod::getPeriod, period)); }

    private PerfPeriod openPeriod(String period) {
        PerfPeriod p = find(period);
        if (p == null) {
            p = new PerfPeriod();
            p.setPeriod(period);
            p.setStatus(OPEN);
            periods.insert(p);
            return periods.selectById(p.getId());   // 先读后改：刚插入的对象没有 version
        }
        if (LOCKED.equals(p.getStatus())) throw new BizException("ops.perf.locked", period);
        return p;
    }

    private void save(PerfPeriod p) { if (periods.updateById(p) == 0) throw new BizException("error.concurrentUpdate"); }

    @Transactional
    public PeriodVO lock(String period) {
        String pd = CostService.checkPeriod(period);
        PerfPeriod p = find(pd);
        if (p == null || p.getCalcAt() == null) throw new BizException("ops.perf.notCalculated", pd);
        if (LOCKED.equals(p.getStatus())) throw new BizException("ops.perf.locked", pd);
        p.setStatus(LOCKED); p.setLockedAt(LocalDateTime.now()); p.setLockedName(CurrentUser.get().displayName());
        save(p);
        return vo(p);
    }

    @Transactional
    public PeriodVO unlock(String period, String reason) {
        String pd = CostService.checkPeriod(period);
        if (reason == null || reason.isBlank()) throw new BizException("ops.cost.reasonRequired");
        if (reason.length() > 200) throw new BizException("ops.cost.reasonTooLong");
        PerfPeriod p = find(pd);
        if (p == null || !LOCKED.equals(p.getStatus())) throw new BizException("ops.perf.notLocked", pd);
        p.setStatus(OPEN); p.setLockedAt(null); p.setLockedName(null); p.setRemark(reason.trim());
        save(p);
        return vo(p);
    }

    // ================================================================ 生成

    /** 指标值：科室（核算单元）与医生。 */
    static final class Bases {
        final Map<String, Map<Long, BigDecimal>> dept = new HashMap<>();
        final Map<String, Map<Long, BigDecimal>> doctor = new HashMap<>();
        final Map<Long, Long> doctorDept = new HashMap<>();
        void d(String ind, Long unit, BigDecimal v) { if (unit != null) dept.computeIfAbsent(ind, k -> new HashMap<>()).merge(unit, v, BigDecimal::add); }
        void p(String ind, Long staff, Long unit, BigDecimal v) {
            if (staff == null) return;
            doctor.computeIfAbsent(ind, k -> new HashMap<>()).merge(staff, v, BigDecimal::add);
            if (unit != null) doctorDept.putIfAbsent(staff, unit);
        }
    }

    Bases bases(String pd) {
        YearMonth ym = YearMonth.parse(pd);
        LocalDate from = ym.atDay(1), to = ym.atEndOfMonth();
        LocalDateTime f = from.atStartOfDay(), t = to.plusDays(1).atStartOfDay(), now = LocalDateTime.now(clock);
        Bases b = new Bases();
        for (VisitRow v : opd.visits(from, to)) {
            if (v.visits() == 0) continue;
            BigDecimal n = BigDecimal.valueOf(v.visits());
            Long u = names.unit(v.deptId());
            b.d("OP_VISITS", u, n);
            b.p("OP_VISITS", v.doctorId(), u, n);
        }
        for (AdmissionRow a : ipd.admissions(f, t)) {
            if (a.dischargedAt() == null || a.dischargedAt().isBefore(f) || !a.dischargedAt().isBefore(t)) continue;
            Long u = names.unit(a.deptId() != null ? a.deptId() : a.wardId());
            b.d("DISCHARGES", u, BigDecimal.ONE);
            b.p("DISCHARGES", a.doctorId(), u, BigDecimal.ONE);
        }
        LocalDate lastDay = to.isAfter(now.toLocalDate()) ? now.toLocalDate() : to;
        Census.forEach(ipd.stays(f, t), from, lastDay, now, (day, s) -> b.d("BED_DAYS", names.unit(s.deptId() != null ? s.deptId() : s.wardId()), BigDecimal.ONE));
        for (IncomeRow r : income(from, to)) {
            String g = BizReportService.group(r.feeCategory());
            if ("SERVICE".equals(g)) {
                BigDecimal net = r.amount().subtract(r.discount());
                Long u = names.unit(r.orderDeptId());
                b.d("SERVICE_REVENUE", u, net);
                b.p("SERVICE_REVENUE", r.doctorId(), u, net);
            } else if ("EXAM".equals(g)) {
                b.d("MEDTECH_ITEMS", names.unit(r.execDeptId()), r.qty());
            }
        }
        CostService.Report cr = cost.report(pd);
        if (cr.state() != null && cr.state().calcAt() != null)
            for (CostService.UnitLine l : cr.units())
                if (l.balance() != null && l.balance().signum() > 0) b.d("SURPLUS", l.deptId(), l.balance());
        return b;
    }

    /** 规则是否适用于该核算单元。 */
    private boolean applies(Rule r, Long unit) {
        if (unit == null) return false;
        if (r.getDeptIds() != null && !r.getDeptIds().isBlank()) return Arrays.asList(r.getDeptIds().split(",")).contains(String.valueOf(unit));
        return r.getDeptClass() == null || r.getDeptClass().equals(names.unitClass(unit));
    }

    static BigDecimal amount(BigDecimal base, BigDecimal rate, boolean pct) {
        BigDecimal a = base.multiply(rate);
        if (pct) a = a.divide(HUNDRED, 2, RoundingMode.HALF_UP);
        return a.setScale(2, RoundingMode.HALF_UP);
    }

    /** 按启用的规则生成本期绩效明细（覆盖上次结果）；考核得分、奖惩不变。 */
    @Transactional
    public Sheet calc(String period) {
        String pd = CostService.checkPeriod(period);
        PerfPeriod p = openPeriod(pd);
        Bases b = bases(pd);
        lines.delete(new LambdaQueryWrapper<Line>().eq(Line::getPeriod, pd));
        for (Rule r : rules.selectList(new LambdaQueryWrapper<Rule>().eq(Rule::getStatus, 1))) {
            boolean pct = PERCENT.contains(r.getIndicator());
            boolean doc = "DOCTOR".equals(r.getTarget());
            Map<Long, BigDecimal> src = (doc ? b.doctor : b.dept).getOrDefault(r.getIndicator(), Map.of());
            for (var e : src.entrySet()) {
                Long unit = doc ? b.doctorDept.get(e.getKey()) : e.getKey();
                if (!applies(r, unit) || e.getValue().signum() == 0) continue;
                Line l = new Line();
                l.setPeriod(pd); l.setRuleId(r.getId()); l.setRuleCode(r.getCode()); l.setRuleName(r.getName()); l.setRuleNameEn(r.getNameEn());
                l.setIndicator(r.getIndicator()); l.setTarget(r.getTarget()); l.setDeptId(unit); l.setStaffId(doc ? e.getKey() : null);
                l.setBase(e.getValue().setScale(2, RoundingMode.HALF_UP)); l.setRate(r.getRate()); l.setAmount(amount(e.getValue(), r.getRate(), pct));
                lines.insert(l);
            }
        }
        p.setCalcAt(LocalDateTime.now());
        p.setCalcName(CurrentUser.get().displayName());
        save(p);
        return sheet(pd);
    }

    // ================================================================ 调整

    /** 科室考核得分（%）：0–200，默认 100；设回 100 即删除。 */
    @Transactional
    public Sheet score(ScoreForm f) {
        if (f == null || f.deptId() == null) throw new BizException("ops.cost.deptRequired");
        String pd = CostService.checkPeriod(f.period());
        if (names.dept(f.deptId()) == null) throw new BizException("ops.cost.deptInvalid");
        BigDecimal s = f.score();
        if (s == null || s.signum() < 0 || s.compareTo(BigDecimal.valueOf(200)) > 0 || s.scale() > 2) throw new BizException("ops.perf.scoreInvalid");
        openPeriod(pd);
        Long unit = names.unit(f.deptId());
        Adjust a = adjusts.selectOne(new LambdaQueryWrapper<Adjust>().eq(Adjust::getPeriod, pd).eq(Adjust::getKind, SCORE).eq(Adjust::getDeptId, unit));
        if (s.compareTo(HUNDRED) == 0) { if (a != null) adjusts.deleteById(a.getId()); }
        else if (a == null) {
            a = new Adjust();
            a.setPeriod(pd); a.setKind(SCORE); a.setDeptId(unit); a.setValue(s.setScale(2, RoundingMode.HALF_UP));
            adjusts.insert(a);
        } else {
            a.setValue(s.setScale(2, RoundingMode.HALF_UP));
            if (adjusts.updateById(a) == 0) throw new BizException("error.concurrentUpdate");
        }
        return sheet(pd);
    }

    private void validate(AdjustForm f) {
        if (f == null || f.deptId() == null) throw new BizException("ops.cost.deptRequired");
        if (names.dept(f.deptId()) == null) throw new BizException("ops.cost.deptInvalid");
        if (f.staffId() != null) {
            names.loadStaff(List.of(f.staffId()));
            if (names.staffName(f.staffId()) == null) throw new BizException("ops.perf.staffInvalid");
        }
        if (f.value() == null || f.value().signum() == 0) throw new BizException("ops.cost.amountRequired");
        if (f.value().scale() > 2 || f.value().abs().compareTo(MAX_AMOUNT) > 0) throw new BizException("ops.cost.amountInvalid");
        if (f.reason() == null || f.reason().isBlank()) throw new BizException("ops.perf.reasonRequired");
        if (f.reason().length() > 200) throw new BizException("ops.cost.reasonTooLong");
    }

    @Transactional
    public AdjustVO addAdjust(AdjustForm f) {
        validate(f);
        String pd = CostService.checkPeriod(f.period());
        openPeriod(pd);
        Adjust a = new Adjust();
        a.setPeriod(pd); a.setKind(AMOUNT); a.setDeptId(names.unit(f.deptId())); a.setStaffId(f.staffId());
        a.setValue(f.value().setScale(2, RoundingMode.HALF_UP)); a.setReason(f.reason().trim());
        adjusts.insert(a);
        return adjustVO(adjusts.selectById(a.getId()));
    }

    private Adjust amountAdjust(Long id) {
        Adjust a = adjusts.selectById(id);
        if (a == null || !AMOUNT.equals(a.getKind())) throw new BizException("ops.perf.adjustNotFound");
        openPeriod(a.getPeriod());
        return a;
    }

    @Transactional
    public AdjustVO updateAdjust(Long id, AdjustForm f) {
        validate(f);
        Adjust a = amountAdjust(id);
        a.setDeptId(names.unit(f.deptId())); a.setStaffId(f.staffId()); a.setValue(f.value().setScale(2, RoundingMode.HALF_UP)); a.setReason(f.reason().trim());
        if (adjusts.updateById(a) == 0) throw new BizException("error.concurrentUpdate");
        return adjustVO(adjusts.selectById(id));
    }

    @Transactional
    public void deleteAdjust(Long id) { adjusts.deleteById(amountAdjust(id).getId()); }

    // ================================================================ 绩效表

    public Sheet sheet(String period) {
        String pd = CostService.checkPeriod(period);
        PerfPeriod p = find(pd);
        List<Line> ls = lines.selectList(new LambdaQueryWrapper<Line>().eq(Line::getPeriod, pd));
        List<Adjust> as = adjusts.selectList(new LambdaQueryWrapper<Adjust>().eq(Adjust::getPeriod, pd).orderByAsc(Adjust::getCreatedAt));
        // 列：按规则快照
        Map<Long, Col> cols = new LinkedHashMap<>();
        ls.stream().sorted(Comparator.comparing(Line::getRuleCode)).forEach(l -> cols.putIfAbsent(l.getRuleId(),
                new Col(l.getRuleId(), l.getRuleCode(), l.getRuleName(), l.getRuleNameEn(), l.getIndicator(), l.getTarget(), l.getRate(),
                        PERCENT.contains(l.getIndicator()))));
        List<Col> deptCols = cols.values().stream().filter(c -> "DEPT".equals(c.target())).toList();
        List<Col> staffCols = cols.values().stream().filter(c -> "DOCTOR".equals(c.target())).toList();
        // 个人
        Map<Long, Map<String, Cell>> sCells = new LinkedHashMap<>();
        Map<Long, Long> sDept = new HashMap<>();
        Map<Long, BigDecimal> sAdj = new HashMap<>();
        Map<Long, Map<String, Cell>> dCells = new LinkedHashMap<>();
        Set<Long> deptIds = new LinkedHashSet<>();
        for (Line l : ls) {
            Cell c = new Cell(l.getBase(), l.getAmount());
            if (l.getStaffId() != null) {
                sCells.computeIfAbsent(l.getStaffId(), k -> new LinkedHashMap<>()).put(String.valueOf(l.getRuleId()), c);
                sDept.putIfAbsent(l.getStaffId(), l.getDeptId());
            } else dCells.computeIfAbsent(l.getDeptId(), k -> new LinkedHashMap<>()).put(String.valueOf(l.getRuleId()), c);
            deptIds.add(l.getDeptId());
        }
        Map<Long, BigDecimal> score = new HashMap<>(), dAdj = new HashMap<>();
        for (Adjust a : as) {
            deptIds.add(a.getDeptId());
            if (SCORE.equals(a.getKind())) score.put(a.getDeptId(), a.getValue());
            else if (a.getStaffId() != null) { sAdj.merge(a.getStaffId(), a.getValue(), BigDecimal::add); sDept.putIfAbsent(a.getStaffId(), a.getDeptId()); sCells.computeIfAbsent(a.getStaffId(), k -> new LinkedHashMap<>()); }
            else dAdj.merge(a.getDeptId(), a.getValue(), BigDecimal::add);
        }
        names.loadStaff(sCells.keySet());
        List<StaffRow> staff = new ArrayList<>();
        Map<Long, BigDecimal> personal = new HashMap<>();
        BigDecimal personalTotal = Z;
        for (var e : sCells.entrySet()) {
            BigDecimal sub = e.getValue().values().stream().map(Cell::amount).reduce(Z, BigDecimal::add);
            BigDecimal adj = sAdj.getOrDefault(e.getKey(), Z), tot = sub.add(adj);
            Long d = sDept.get(e.getKey());
            personal.merge(d, tot, BigDecimal::add);
            personalTotal = personalTotal.add(tot);
            staff.add(new StaffRow(e.getKey(), names.staffName(e.getKey()), names.staffNameEn(e.getKey()), d, names.deptName(d), names.deptNameEn(d),
                    e.getValue(), sub, adj, tot));
        }
        staff.sort(Comparator.comparing(StaffRow::total, Comparator.reverseOrder()));
        List<DeptRow> depts = new ArrayList<>();
        BigDecimal deptTotal = Z, total = Z;
        List<Long> ordered = new ArrayList<>(deptIds);
        ordered.sort(Comparator.comparing((Long u) -> OpsNames.CLASSES.indexOf(names.unitClass(u))).thenComparing(u -> sortNo(u)).thenComparing(u -> code(u)));
        for (Long u : ordered) {
            Map<String, Cell> cells = dCells.getOrDefault(u, Map.of());
            BigDecimal sub = cells.values().stream().map(Cell::amount).reduce(Z, BigDecimal::add);
            BigDecimal sc = score.getOrDefault(u, HUNDRED.setScale(2));
            BigDecimal scored = sub.multiply(sc).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            BigDecimal adj = dAdj.getOrDefault(u, Z), dt = scored.add(adj), per = personal.getOrDefault(u, Z);
            deptTotal = deptTotal.add(dt);
            total = total.add(dt).add(per);
            depts.add(new DeptRow(u, names.deptName(u), names.deptNameEn(u), names.unitClass(u), cells, sub, sc, scored, adj, dt, per, dt.add(per)));
        }
        boolean usesSurplus = cols.values().stream().anyMatch(c -> "SURPLUS".equals(c.indicator()))
                || rules.selectCount(new LambdaQueryWrapper<Rule>().eq(Rule::getStatus, 1).eq(Rule::getIndicator, "SURPLUS")) > 0;
        CostService.Report cr = usesSurplus ? cost.report(pd) : null;
        boolean costCalc = cr != null && cr.state() != null && cr.state().calcAt() != null;
        List<AdjustVO> av = as.stream().map(this::adjustVO).toList();
        return new Sheet(pd, p == null ? null : vo(p), costCalc, usesSurplus, deptCols, staffCols, depts, staff, deptTotal, personalTotal, total, av);
    }

    // ================================================================ 工具

    private RuleVO ruleVO(Rule r) {
        List<String> ids = r.getDeptIds() == null || r.getDeptIds().isBlank() ? List.of() : List.of(r.getDeptIds().split(","));
        List<String> dn = ids.stream().map(i -> {
            Dept d = names.dept(Long.valueOf(i));
            return d == null ? i : OpsNames.pick(d.getName(), d.getNameEn());
        }).toList();
        return new RuleVO(r.getId(), r.getCode(), r.getName(), r.getNameEn(), r.getIndicator(), r.getTarget(), r.getDeptClass(), ids, dn, r.getRate(),
                PERCENT.contains(r.getIndicator()), r.getSortNo(), r.getStatus(), r.getRemark());
    }

    private AdjustVO adjustVO(Adjust a) {
        if (a.getStaffId() != null) names.loadStaff(List.of(a.getStaffId()));
        return new AdjustVO(a.getId(), a.getKind(), a.getDeptId(), names.deptName(a.getDeptId()), names.deptNameEn(a.getDeptId()), a.getStaffId(),
                a.getStaffId() == null ? null : names.staffName(a.getStaffId()), a.getStaffId() == null ? null : names.staffNameEn(a.getStaffId()),
                a.getValue(), a.getReason(), a.getUpdatedAt());
    }

    private static PeriodVO vo(PerfPeriod p) {
        return new PeriodVO(p.getPeriod(), p.getStatus(), p.getCalcAt(), p.getCalcName(), p.getLockedAt(), p.getLockedName(), p.getRemark());
    }

    private int sortNo(Long u) { Dept d = names.dept(u); return d == null || d.getSortNo() == null ? 0 : d.getSortNo(); }
    private String code(Long u) { Dept d = names.dept(u); return d == null ? String.valueOf(u) : d.getCode(); }
    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }
}

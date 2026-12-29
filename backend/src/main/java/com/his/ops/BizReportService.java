package com.his.ops;

import com.his.billing.BillingStatsService;
import com.his.billing.BillingStatsService.IncomeRow;
import com.his.billing.BillingStatsService.ReceiptRow;
import com.his.ipd.IpdStatsService;
import com.his.ipd.IpdStatsService.AdmissionRow;
import com.his.ipd.IpdStatsService.StayRow;
import com.his.opd.OpdStatsService;
import com.his.opd.OpdStatsService.VisitRow;
import com.his.org.Dept;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 经营报表（OPS-05）：门急诊量、住院量、床位使用率、平均住院日、床位周转、次均费用、收入构成（药占比、耗占比、检查检验占比）、
 * 医保支付占比；按科室、医生、病区分析；与上一期（等长的前一段时间）对比；趋势按日（62 天以内）或按月。
 * <ul>
 *   <li>门诊人次 = 已挂号且未退号（按就诊日期）；急诊 = 急诊号别，或参数 ops.emergencyDepts 指定科室的挂号。</li>
 *   <li>入院按入院登记时间；期末在院 = 期末时刻在床的人数（已登记未入科的不算）。</li>
 *   <li>实际占用床日 = 每日 24 时在床人数之和（当天未过完按当前时刻）；实际开放床日 = 当前开放床位数 × 天数（不追溯床位变动）。</li>
 *   <li>床位使用率 = 占用床日 ÷ 开放床日；出院者平均住院日 = 出院者住院天数之和 ÷ 出院人数（当天入出院计 1 天）；床位周转次数 = 出院人数 ÷ 平均开放床位数。</li>
 *   <li>收入口径同财务核算（实收）；药品 = 西药、中成药、中药饮片；卫生材料；检查检验 = 检查费、化验费；其余为医疗服务。</li>
 * </ul>
 */
@Service
public class BizReportService {
    public static final List<String> GROUPS = List.of("DRUG", "MATERIAL", "EXAM", "SERVICE");
    private static final Set<String> DRUG_FEES = Set.of("WESTERN", "PATENT", "HERB", "DRUG");
    private static final Set<String> MATERIAL_FEES = Set.of("MATERIAL");
    private static final Set<String> EXAM_FEES = Set.of("EXAM", "LAB");
    private static final BigDecimal Z = BigDecimal.ZERO.setScale(2);
    static final int DAY_TREND_MAX = 62;

    public record Kpis(int opVisits, int emergencyVisits, int bookedVisits, BigDecimal bookedRate, int seen, int cancelled, int noShow,
                       BigDecimal opNet, BigDecimal opPerVisit,
                       int admissions, int discharges, int inHospital, int openBeds, long openBedDays, long occupiedBedDays, BigDecimal bedUsage,
                       BigDecimal alos, BigDecimal turnover, BigDecimal ipNet, BigDecimal ipPerDischarge, BigDecimal ipDrugPerDischarge,
                       BigDecimal netIncome, BigDecimal drugRatio, BigDecimal materialRatio, BigDecimal examRatio, BigDecimal serviceRatio,
                       BigDecimal insuranceShare) {}
    public record TrendPoint(String label, int opVisits, int emergencyVisits, int admissions, int discharges, long bedDays, BigDecimal net) {}
    public record Composition(String key, BigDecimal op, BigDecimal ip, BigDecimal amount, BigDecimal share) {}
    public record OpdDeptLine(Long deptId, String name, String nameEn, int visits, int emergency, int booked, int seen, int cancelled, BigDecimal net,
                              BigDecimal perVisit, BigDecimal share) {}
    public record DoctorLine(Long doctorId, String name, String nameEn, String deptName, String deptNameEn, int visits, int seen, BigDecimal net,
                             BigDecimal perVisit) {}
    public record WardLine(Long wardId, String name, String nameEn, int beds, int admissions, int discharges, int inHospital, long openBedDays,
                           long occupiedBedDays, BigDecimal usage, BigDecimal alos, BigDecimal turnover) {}
    public record Overview(LocalDate from, LocalDate to, LocalDate prevFrom, LocalDate prevTo, String granularity, Kpis kpis, Kpis prev,
                           List<TrendPoint> trend, List<Composition> composition, List<OpdDeptLine> opDepts, List<DoctorLine> doctors,
                           List<WardLine> wards) {}

    private final BillingStatsService billing;
    private final OpdStatsService opd;
    private final IpdStatsService ipd;
    private final OpsNames names;
    private final ParamService params;
    private final Clock clock;


    private OpsIncome extraIncome;

    /** 并入已入账的应急收费（单元测试不注入时只取收费系统收入）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setExtraIncome(OpsIncome x) { this.extraIncome = x; }

    private java.util.List<com.his.billing.BillingStatsService.IncomeRow> income(java.time.LocalDate from, java.time.LocalDate to) {
        var rows = billing.income(from, to);
        return extraIncome == null ? rows : extraIncome.withEmergency(rows, from, to);
    }

    public BizReportService(BillingStatsService billing, OpdStatsService opd, IpdStatsService ipd, OpsNames names, ParamService params,
                            Optional<Clock> clock) {
        this.billing = billing; this.opd = opd; this.ipd = ipd; this.names = names; this.params = params;
        this.clock = clock.orElse(Clock.systemDefaultZone());
    }

    public Overview overview(LocalDate from, LocalDate to) {
        FinanceReportService.checkRange(from, to);
        long len = ChronoUnit.DAYS.between(from, to);
        LocalDate prevTo = from.minusDays(1), prevFrom = prevTo.minusDays(len);
        Data cur = load(from, to), prev = load(prevFrom, prevTo);
        String gran = len + 1 <= DAY_TREND_MAX ? "DAY" : "MONTH";
        return new Overview(from, to, prevFrom, prevTo, gran, kpis(cur), kpis(prev), trend(cur, gran), composition(cur), opDepts(cur), doctors(cur),
                wards(cur));
    }

    // ------------------------------------------------------------------ 取数

    /** 一个期间的原始数据和派生的床日。 */
    private final class Data {
        LocalDate from, to;
        List<VisitRow> visits; List<IncomeRow> income; List<ReceiptRow> receipts; List<AdmissionRow> adms; List<StayRow> stays;
        Map<Long, Integer> beds = new HashMap<>();
        Set<Long> emergencyDepts;
        /** 已过去的天数（不含未来日期），用于开放床日。 */
        long elapsedDays;
        /** 床日：日期 → 病区 → 24 时在床人数。 */
        Map<LocalDate, Map<Long, Integer>> census = new TreeMap<>();
        Map<Long, BillingStatsService.VisitFee> dischargeFees = Map.of();

        boolean emergency(VisitRow v) { return "EMERGENCY".equals(v.clinicType()) || (v.deptId() != null && emergencyDepts.contains(v.deptId())); }
        boolean in(LocalDateTime t) { return t != null && !t.toLocalDate().isBefore(from) && !t.toLocalDate().isAfter(to); }
        List<AdmissionRow> admitted() { return adms.stream().filter(a -> in(a.admittedAt())).toList(); }
        List<AdmissionRow> discharged() { return adms.stream().filter(a -> in(a.dischargedAt())).toList(); }
        /** 期末在院：期末时刻（今天按当前时刻）在床的住院记录；已登记未入科的不算。 */
        List<StayRow> inHospital() {
            LocalDateTime end = endInstant();
            return stays.stream().filter(s -> s.startAt().isBefore(end) && (s.endAt() == null || s.endAt().isAfter(end))).toList();
        }
        LocalDateTime endInstant() {
            LocalDateTime now = LocalDateTime.now(clock), end = to.plusDays(1).atStartOfDay();
            return end.isAfter(now) ? now : end;
        }
    }

    private Data load(LocalDate from, LocalDate to) {
        Data d = new Data();
        d.from = from; d.to = to;
        LocalDateTime f = from.atStartOfDay(), t = to.plusDays(1).atStartOfDay();
        d.visits = opd.visits(from, to);
        d.income = income(from, to);
        d.receipts = billing.receipts(from, to);
        d.adms = ipd.admissions(f, t);
        d.stays = ipd.stays(f, t);
        ipd.openBeds().forEach(b -> d.beds.put(b.wardId(), b.beds()));
        d.emergencyDepts = emergencyDepts();
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate lastDay = to.isAfter(now.toLocalDate()) ? now.toLocalDate() : to;
        d.elapsedDays = lastDay.isBefore(from) ? 0 : ChronoUnit.DAYS.between(from, lastDay) + 1;
        // 每日 24 时（当天按当前时刻）在床人数
        Census.forEach(d.stays, from, lastDay, now, (day, s) -> d.census.computeIfAbsent(day, x -> new HashMap<>()).merge(s.wardId(), 1, Integer::sum));
        d.dischargeFees = billing.ipVisitFees(d.discharged().stream().map(AdmissionRow::id).toList());
        return d;
    }

    private Set<Long> emergencyDepts() {
        Set<Long> ids = new HashSet<>();
        String codes = params.get("ops.emergencyDepts", "");
        Set<String> want = new HashSet<>();
        for (String c : codes.split(",")) if (!c.isBlank()) want.add(c.trim());
        for (Dept d : names.allDepts()) if (want.contains(d.getCode())) ids.add(d.getId());
        return ids;
    }

    // ------------------------------------------------------------------ 指标

    private Kpis kpis(Data d) {
        int visits = 0, emer = 0, booked = 0, seen = 0, cancelled = 0, noShow = 0;
        for (VisitRow v : d.visits) {
            visits += v.visits(); seen += v.seen(); cancelled += v.cancelled(); noShow += v.noShow();
            if (d.emergency(v)) emer += v.visits();
            if (v.booked()) booked += v.visits();
        }
        BigDecimal opNet = Z, ipNet = Z;
        Map<String, BigDecimal> grp = new HashMap<>();
        for (IncomeRow r : d.income) {
            BigDecimal net = r.amount().subtract(r.discount());
            if ("IP".equals(r.kind())) ipNet = ipNet.add(net); else opNet = opNet.add(net);
            grp.merge(group(r.feeCategory()), net, BigDecimal::add);
        }
        BigDecimal total = opNet.add(ipNet);
        List<AdmissionRow> dis = d.discharged();
        long alosDays = dis.stream().mapToLong(a -> Math.max(1, ChronoUnit.DAYS.between(a.admittedAt().toLocalDate(), a.dischargedAt().toLocalDate()))).sum();
        int openBeds = d.beds.values().stream().mapToInt(Integer::intValue).sum();
        long openBedDays = openBeds * d.elapsedDays;
        long occupied = d.census.values().stream().flatMap(m -> m.values().stream()).mapToLong(Integer::longValue).sum();
        BigDecimal ipFee = dis.stream().map(a -> d.dischargeFees.getOrDefault(a.id(), new BillingStatsService.VisitFee(Z, Z)).amount())
                .reduce(Z, BigDecimal::add);
        BigDecimal ipDrug = dis.stream().map(a -> d.dischargeFees.getOrDefault(a.id(), new BillingStatsService.VisitFee(Z, Z)).drug())
                .reduce(Z, BigDecimal::add);
        BigDecimal ins = Z, recAll = Z;
        for (ReceiptRow r : d.receipts) {
            if ("DEPOSIT".equals(r.bizType())) continue;
            recAll = recAll.add(r.amount());
            if ("INS_FUND".equals(r.method()) || "INS_ACCT".equals(r.method())) ins = ins.add(r.amount());
        }
        BigDecimal avgBeds = d.elapsedDays == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(openBedDays).divide(BigDecimal.valueOf(d.elapsedDays), 4, RoundingMode.HALF_UP);
        return new Kpis(visits, emer, booked, ratio(booked, visits), seen, cancelled, noShow, opNet, avg(opNet, visits),
                d.admitted().size(), dis.size(), d.inHospital().size(), openBeds, openBedDays, occupied, ratio(occupied, openBedDays),
                dis.isEmpty() ? null : BigDecimal.valueOf(alosDays).divide(BigDecimal.valueOf(dis.size()), 1, RoundingMode.HALF_UP),
                avgBeds.signum() == 0 ? null : BigDecimal.valueOf(dis.size()).divide(avgBeds, 2, RoundingMode.HALF_UP),
                ipNet, avg(ipFee, dis.size()), avg(ipDrug, dis.size()),
                total, share(grp.get("DRUG"), total), share(grp.get("MATERIAL"), total), share(grp.get("EXAM"), total), share(grp.get("SERVICE"), total),
                share(ins, recAll));
    }

    static String group(String fee) {
        if (fee == null) return "SERVICE";
        if (DRUG_FEES.contains(fee)) return "DRUG";
        if (MATERIAL_FEES.contains(fee)) return "MATERIAL";
        if (EXAM_FEES.contains(fee)) return "EXAM";
        return "SERVICE";
    }

    private List<Composition> composition(Data d) {
        Map<String, BigDecimal[]> m = new LinkedHashMap<>();
        GROUPS.forEach(g -> m.put(g, new BigDecimal[]{Z, Z}));
        BigDecimal total = Z;
        for (IncomeRow r : d.income) {
            BigDecimal net = r.amount().subtract(r.discount());
            m.get(group(r.feeCategory()))["IP".equals(r.kind()) ? 1 : 0] = m.get(group(r.feeCategory()))["IP".equals(r.kind()) ? 1 : 0].add(net);
            total = total.add(net);
        }
        List<Composition> out = new ArrayList<>();
        for (var e : m.entrySet()) {
            BigDecimal amt = e.getValue()[0].add(e.getValue()[1]);
            out.add(new Composition(e.getKey(), e.getValue()[0], e.getValue()[1], amt, share(amt, total)));
        }
        return out;
    }

    private List<TrendPoint> trend(Data d, String gran) {
        Map<String, int[]> cnt = new TreeMap<>();
        Map<String, long[]> bed = new TreeMap<>();
        Map<String, BigDecimal> net = new TreeMap<>();
        for (LocalDate day = d.from; !day.isAfter(d.to); day = day.plusDays(1)) {
            String k = key(day, gran);
            cnt.putIfAbsent(k, new int[4]); bed.putIfAbsent(k, new long[1]); net.putIfAbsent(k, Z);
        }
        for (VisitRow v : d.visits) {
            int[] c = cnt.get(key(v.day(), gran));
            c[0] += v.visits();
            if (d.emergency(v)) c[1] += v.visits();
        }
        for (AdmissionRow a : d.admitted()) cnt.get(key(a.admittedAt().toLocalDate(), gran))[2]++;
        for (AdmissionRow a : d.discharged()) cnt.get(key(a.dischargedAt().toLocalDate(), gran))[3]++;
        d.census.forEach((day, m) -> bed.get(key(day, gran))[0] += m.values().stream().mapToLong(Integer::longValue).sum());
        for (IncomeRow r : d.income) net.merge(key(r.day(), gran), r.amount().subtract(r.discount()), BigDecimal::add);
        List<TrendPoint> out = new ArrayList<>();
        cnt.forEach((k, c) -> out.add(new TrendPoint(k, c[0], c[1], c[2], c[3], bed.get(k)[0], net.get(k))));
        return out;
    }

    private static String key(LocalDate d, String gran) { return "DAY".equals(gran) ? d.toString() : d.toString().substring(0, 7); }

    private List<OpdDeptLine> opDepts(Data d) {
        Map<Long, int[]> m = new LinkedHashMap<>();
        for (VisitRow v : d.visits) {
            int[] c = m.computeIfAbsent(v.deptId(), x -> new int[5]);
            c[0] += v.visits(); c[3] += v.seen(); c[4] += v.cancelled();
            if (d.emergency(v)) c[1] += v.visits();
            if (v.booked()) c[2] += v.visits();
        }
        Map<Long, BigDecimal> net = new HashMap<>();
        BigDecimal total = Z;
        for (IncomeRow r : d.income) {
            if ("IP".equals(r.kind())) continue;
            BigDecimal n = r.amount().subtract(r.discount());
            net.merge(r.orderDeptId(), n, BigDecimal::add);
            total = total.add(n);
            m.computeIfAbsent(r.orderDeptId(), x -> new int[5]);
        }
        List<OpdDeptLine> out = new ArrayList<>();
        for (var e : m.entrySet()) {
            int[] c = e.getValue();
            BigDecimal n = net.getOrDefault(e.getKey(), Z);
            out.add(new OpdDeptLine(e.getKey(), names.deptName(e.getKey()), names.deptNameEn(e.getKey()), c[0], c[1], c[2], c[3], c[4], n, avg(n, c[0]),
                    share(n, total)));
        }
        out.sort(Comparator.comparingInt(OpdDeptLine::visits).reversed().thenComparing(OpdDeptLine::net, Comparator.reverseOrder()));
        return out;
    }

    private List<DoctorLine> doctors(Data d) {
        Map<Long, int[]> m = new LinkedHashMap<>();
        Map<Long, Long> dept = new HashMap<>();
        for (VisitRow v : d.visits) {
            if (v.doctorId() == null) continue;
            int[] c = m.computeIfAbsent(v.doctorId(), x -> new int[2]);
            c[0] += v.visits(); c[1] += v.seen();
            dept.putIfAbsent(v.doctorId(), v.deptId());
        }
        Map<Long, BigDecimal> net = new HashMap<>();
        for (IncomeRow r : d.income) {
            if ("IP".equals(r.kind()) || r.doctorId() == null) continue;
            net.merge(r.doctorId(), r.amount().subtract(r.discount()), BigDecimal::add);
            m.computeIfAbsent(r.doctorId(), x -> new int[2]);
            dept.putIfAbsent(r.doctorId(), r.orderDeptId());
        }
        names.loadStaff(m.keySet());
        List<DoctorLine> out = new ArrayList<>();
        for (var e : m.entrySet()) {
            BigDecimal n = net.getOrDefault(e.getKey(), Z);
            Long dp = dept.get(e.getKey());
            out.add(new DoctorLine(e.getKey(), names.staffName(e.getKey()), names.staffNameEn(e.getKey()), names.deptName(dp), names.deptNameEn(dp),
                    e.getValue()[0], e.getValue()[1], n, avg(n, e.getValue()[0])));
        }
        out.sort(Comparator.comparingInt(DoctorLine::visits).reversed().thenComparing(DoctorLine::net, Comparator.reverseOrder()));
        return out;
    }

    private List<WardLine> wards(Data d) {
        // 入院计入首个床位所在病区（尚未入科的按登记病区）
        Map<Long, Long> firstWard = new HashMap<>();
        Map<Long, LocalDateTime> firstAt = new HashMap<>();
        for (StayRow s : d.stays) {
            LocalDateTime at = firstAt.get(s.admissionId());
            if (at == null || s.startAt().isBefore(at)) { firstAt.put(s.admissionId(), s.startAt()); firstWard.put(s.admissionId(), s.wardId()); }
        }
        Set<Long> wardIds = new TreeSet<>(d.beds.keySet());
        Map<Long, int[]> c = new HashMap<>();
        Map<Long, Long> alos = new HashMap<>();
        for (AdmissionRow a : d.admitted()) {
            Long w = firstWard.getOrDefault(a.id(), a.wardId());
            if (w != null) { wardIds.add(w); c.computeIfAbsent(w, x -> new int[3])[0]++; }
        }
        for (AdmissionRow a : d.discharged()) {
            if (a.wardId() == null) continue;
            wardIds.add(a.wardId());
            c.computeIfAbsent(a.wardId(), x -> new int[3])[1]++;
            alos.merge(a.wardId(), Math.max(1, ChronoUnit.DAYS.between(a.admittedAt().toLocalDate(), a.dischargedAt().toLocalDate())), Long::sum);
        }
        for (StayRow st : d.inHospital()) if (st.wardId() != null) { wardIds.add(st.wardId()); c.computeIfAbsent(st.wardId(), x -> new int[3])[2]++; }
        Map<Long, Long> occ = new HashMap<>();
        d.census.values().forEach(m -> m.forEach((w, n) -> { if (w != null) { wardIds.add(w); occ.merge(w, n.longValue(), Long::sum); } }));
        List<WardLine> out = new ArrayList<>();
        for (Long w : wardIds) {
            int beds = d.beds.getOrDefault(w, 0);
            int[] x = c.getOrDefault(w, new int[3]);
            long open = beds * d.elapsedDays, o = occ.getOrDefault(w, 0L);
            BigDecimal avgBeds = d.elapsedDays == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(open).divide(BigDecimal.valueOf(d.elapsedDays), 4, RoundingMode.HALF_UP);
            out.add(new WardLine(w, names.deptName(w), names.deptNameEn(w), beds, x[0], x[1], x[2], open, o, ratio(o, open),
                    x[1] == 0 ? null : BigDecimal.valueOf(alos.getOrDefault(w, 0L)).divide(BigDecimal.valueOf(x[1]), 1, RoundingMode.HALF_UP),
                    avgBeds.signum() == 0 ? null : BigDecimal.valueOf(x[1]).divide(avgBeds, 2, RoundingMode.HALF_UP)));
        }
        return out;
    }

    // ------------------------------------------------------------------ 工具

    private static BigDecimal ratio(long a, long b) { return b == 0 ? null : BigDecimal.valueOf(a).divide(BigDecimal.valueOf(b), 4, RoundingMode.HALF_UP); }
    private static BigDecimal share(BigDecimal a, BigDecimal b) {
        return b == null || b.signum() == 0 ? null : (a == null ? BigDecimal.ZERO : a).divide(b, 4, RoundingMode.HALF_UP);
    }
    private static BigDecimal avg(BigDecimal a, int n) { return n == 0 ? null : a.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP); }
}

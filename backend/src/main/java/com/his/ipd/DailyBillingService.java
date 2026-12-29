package com.his.ipd;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.Charge;
import com.his.billing.ChargeService;
import com.his.billing.SettlementService;
import com.his.catalog.ClinicalItemCharge;
import com.his.catalog.ItemChargeService;
import com.his.common.exception.BizException;
import com.his.ipd.IpdEntities.Admission;
import com.his.ipd.IpdEntities.Bed;
import com.his.ipd.IpdEntities.BedStay;
import com.his.ipd.IpdEntities.DayCharge;
import com.his.system.service.ParamService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 住院按日自动计费：床位费、护理费、住院诊查费（参数 ipd.dailyItems）。
 * <ul>
 *   <li>算入不算出：入科当天计，出院当天不计；当天入出院的计 1 天。</li>
 *   <li>按每天 0 点的状态计整天：0 点所在床位、0 点有效的护理等级；入科当天（0 点还没有）按当天第一个床位 / 护理等级。
 *       当天转床、改护理等级从次日起按新标准计。</li>
 *   <li>每天凌晨定时计当天，入科时立即计入科当天，护理等级医嘱校对后立即补计；停机漏计的日子下次运行时自动补上。</li>
 *   <li>每人每天每类只计一次（ipd_day_charge 唯一约束）。请假等不应计的天数由病区在费用明细里冲账。</li>
 * </ul>
 */
@Slf4j
@Service
public class DailyBillingService {
    private final IpdMappers.AdmissionMapper admissions;
    private final IpdMappers.BedStayMapper stays;
    private final IpdMappers.BedMapper beds;
    private final IpdMappers.DayChargeMapper days;
    private final ChargeService charges;
    private final ItemChargeService itemCharges;
    private final ParamService params;
    private final ObjectProvider<CareLevelProvider> careLevels;
    private final TransactionTemplate tx;

    public DailyBillingService(IpdMappers.AdmissionMapper admissions, IpdMappers.BedStayMapper stays, IpdMappers.BedMapper beds,
                               IpdMappers.DayChargeMapper days, ChargeService charges, ItemChargeService itemCharges, ParamService params,
                               ObjectProvider<CareLevelProvider> careLevels, PlatformTransactionManager tm) {
        this.admissions = admissions; this.stays = stays; this.beds = beds; this.days = days; this.charges = charges;
        this.itemCharges = itemCharges; this.params = params; this.careLevels = careLevels; this.tx = new TransactionTemplate(tm);
    }

    /** 一次计费结果：新计的记录数、金额，跳过的原因（如床位没有对应收费项目）。 */
    public record RunResult(int admissions, int records, BigDecimal amount, List<String> warnings) {}

    /** 定时：每 30 分钟检查一次（凌晨 0 点后第一次运行计当天，漏计的补上）。 */
    @Scheduled(initialDelay = 60_000, fixedDelay = 1_800_000)
    public void job() {
        try {
            RunResult r = runAll();
            if (r.records() > 0) log.info("住院每日计费：{} 人 {} 条，{} 元", r.admissions(), r.records(), r.amount());
            r.warnings().forEach(w -> log.warn("住院每日计费：{}", w));
        } catch (Exception e) {
            log.error("住院每日计费失败", e);
        }
    }

    /** 所有在院（及已出院未结算）患者补计到今天。 */
    public synchronized RunResult runAll() {
        List<Long> ids = admissions.selectList(new LambdaQueryWrapper<Admission>()
                .in(Admission::getStatus, Admission.IN_WARD, Admission.TRANSFERRING, Admission.DISCHARGED).isNotNull(Admission::getWardInAt)
                .select(Admission::getId)).stream().map(Admission::getId).toList();
        return run(ids);
    }

    /** 指定患者补计到今天（各自一个事务，一个失败不影响其他人）。 */
    public synchronized RunResult run(Collection<Long> admissionIds) {
        int people = 0, n = 0;
        BigDecimal amount = BigDecimal.ZERO;
        List<String> warnings = new ArrayList<>();
        for (Long id : admissionIds) {
            try {
                List<DayCharge> done = tx.execute(s -> bill(id, warnings));
                if (done != null && !done.isEmpty()) {
                    people++;
                    n += done.size();
                    amount = amount.add(done.stream().map(DayCharge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
                }
            } catch (DuplicateKeyException e) {
                log.info("住院每日计费：住院记录 {} 正被其他节点计费，跳过", id);
            } catch (Exception e) {
                log.error("住院每日计费：住院记录 {} 失败", id, e);
                warnings.add(id + ": " + e.getMessage());
            }
        }
        return new RunResult(people, n, amount, warnings);
    }

    /** 当前事务提交后为该患者补计（入科、护理等级校对后调用）；不在事务中则立即执行。失败只记日志，定时任务会再补。 */
    public void billAfterCommit(Long admissionId) {
        Runnable r = () -> {
            try { run(List.of(admissionId)); } catch (Exception e) { log.error("住院每日计费：住院记录 {} 失败", admissionId, e); }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { r.run(); }
            });
        } else r.run();
    }

    /**
     * 冲销某天及以后的自动计费（出院当天不计费：出院登记时调用；撤销入科等也可调用）。在调用方事务中执行。
     * keepFirstDay 为 true 时保留入科当天（当天入出院计 1 天）。
     */
    public int reverseFrom(Long admissionId, LocalDate from, boolean keepFirstDay, String reason) {
        Admission a = admissions.selectById(admissionId);
        if (a == null) throw BizException.notFound("admission");
        LocalDate first = a.getWardInAt() == null ? null : a.getWardInAt().toLocalDate();
        int n = 0;
        for (DayCharge d : days.selectList(new LambdaQueryWrapper<DayCharge>().eq(DayCharge::getAdmissionId, admissionId)
                .ge(DayCharge::getBillDate, from).eq(DayCharge::getStatus, DayCharge.CHARGED))) {
            if (keepFirstDay && d.getBillDate().equals(first)) continue;
            charges.reverse(ChargeService.SOURCE_DAY, d.getId(), null, reason, null);
            d.setStatus(DayCharge.REVERSED);
            d.setReverseReason(reason);
            if (days.updateById(d) != 1) throw new BizException("error.concurrentUpdate");
            n++;
        }
        return n;
    }

    /** 撤销出院：出院时冲销的日子恢复为未计费（随后补计）。在调用方事务中执行。 */
    public void restoreFrom(Long admissionId, LocalDate from, String reason) {
        days.purgeReversed(admissionId, from, reason);
    }

    /** 撤销入院：作废全部自动计费（费用明细作废，不留负数行）。在调用方事务中执行。 */
    public void cancelAll(Long admissionId, String reason) {
        for (DayCharge d : days.selectList(new LambdaQueryWrapper<DayCharge>().eq(DayCharge::getAdmissionId, admissionId)
                .eq(DayCharge::getStatus, DayCharge.CHARGED))) {
            charges.cancel(ChargeService.SOURCE_DAY, d.getId());
            d.setStatus(DayCharge.REVERSED);
            d.setReverseReason(reason);
            if (days.updateById(d) != 1) throw new BizException("error.concurrentUpdate");
        }
    }

    /** 某患者的每日计费记录（按日期）。 */
    public List<DayCharge> records(Long admissionId) {
        return days.selectList(new LambdaQueryWrapper<DayCharge>().eq(DayCharge::getAdmissionId, admissionId)
                .orderByAsc(DayCharge::getBillDate).orderByAsc(DayCharge::getKind));
    }

    // ------------------------------------------------------------------ 计一个人

    private List<DayCharge> bill(Long admissionId, List<String> warnings) {
        Admission a = admissions.selectById(admissionId);
        if (a == null || a.getWardInAt() == null) return List.of();
        // 转科中（已转出、未接收）照常计护理费、诊查费；床位按 0 点所在床位，否则当天接收后的新床位
        if (!Set.of(Admission.IN_WARD, Admission.TRANSFERRING, Admission.DISCHARGED).contains(a.getStatus())) return List.of();
        LocalDate first = a.getWardInAt().toLocalDate(), today = LocalDate.now();
        LocalDate last = today;
        if (Admission.DISCHARGED.equals(a.getStatus()) && a.getDischargedAt() != null) {
            last = a.getDischargedAt().toLocalDate().minusDays(1);   // 出院当天不计
            if (last.isBefore(first)) last = first;                  // 当天入出院计 1 天
        }
        LocalDate floor = today.minusDays(Math.max(1, params.getInt("ipd.dailyBillingDays", 62)));
        LocalDate start = first.isBefore(floor) ? floor : first;
        if (start.isAfter(last)) return List.of();

        // 已计的（含已冲销的）：每天每类一次
        Set<String> billed = days.selectList(new LambdaQueryWrapper<DayCharge>().eq(DayCharge::getAdmissionId, admissionId)
                        .ge(DayCharge::getBillDate, start).select(DayCharge::getBillDate, DayCharge::getKind, DayCharge::getItemCode)).stream()
                .flatMap(d -> DayCharge.CONSULT.equals(d.getKind())
                        ? java.util.stream.Stream.of(d.getBillDate() + ":" + d.getKind() + ":" + d.getItemCode())
                        : java.util.stream.Stream.of(d.getBillDate() + ":" + d.getKind()))
                .collect(Collectors.toSet());
        List<BedStay> stayList = stays.selectList(new LambdaQueryWrapper<BedStay>().eq(BedStay::getAdmissionId, admissionId)
                .orderByAsc(BedStay::getStartAt));
        Map<Long, Bed> bedMap = stayList.isEmpty() ? Map.of() : beds.selectByIds(stayList.stream().map(BedStay::getBedId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Bed::getId, b -> b));
        CareLevelProvider provider = careLevels.getIfAvailable();
        List<CareLevelProvider.CareLevel> levels = provider == null ? List.of() : provider.levels(List.of(admissionId));
        List<String> consult = consultItems();
        LocalDateTime now = LocalDateTime.now();

        List<DayCharge> out = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(last); d = d.plusDays(1)) {
            LocalDateTime t0 = d.atStartOfDay(), t1 = d.plusDays(1).atStartOfDay();
            // 床位：0 点所在的床位，入科当天取当天第一个
            if (!billed.contains(d + ":" + DayCharge.BED)) {
                BedStay s = pick(stayList, BedStay::getStartAt, BedStay::getEndAt, t0, t1, now);
                Bed b = s == null ? null : bedMap.get(s.getBedId());
                if (b != null) {
                    if (b.getChargeItemCode() == null) warnings.add(a.getAdmissionNo() + " " + d + " bed " + b.getBedNo() + " has no charge item");
                    else {
                        DayCharge r = record(a, d, DayCharge.BED, "CHARGE", b.getChargeItemCode(), b.getId());
                        List<Charge> rows = charges.createAt(a.getPatientId(), a.getId(), List.of(line(a, "CHARGE", b.getChargeItemCode(), BigDecimal.ONE, r.getId())), chargeTime(a, d));
                        out.add(finish(r, rows));
                    }
                }
            }
            // 护理费：0 点有效的护理等级，否则当天第一个
            if (!billed.contains(d + ":" + DayCharge.NURSING)) {
                CareLevelProvider.CareLevel l = pick(levels, CareLevelProvider.CareLevel::from, CareLevelProvider.CareLevel::to, t0, t1, now);
                if (l != null) {
                    DayCharge r = billItem(a, d, DayCharge.NURSING, l.itemCode(), warnings);
                    if (r != null) out.add(r);
                }
            }
            // 诊查费：每天按参数项目计
            for (String code : consult) {
                if (billed.contains(d + ":" + DayCharge.CONSULT + ":" + code)) continue;
                DayCharge r = billItem(a, d, DayCharge.CONSULT, code, warnings);
                if (r != null) out.add(r);
            }
        }
        return out;
    }

    /** 0 点有效的那一段；没有则取当天开始的第一段（且已经开始）。 */
    private static <T> T pick(List<T> list, java.util.function.Function<T, LocalDateTime> from, java.util.function.Function<T, LocalDateTime> to,
                              LocalDateTime t0, LocalDateTime t1, LocalDateTime now) {
        for (T x : list) {
            LocalDateTime f = from.apply(x), e = to.apply(x);
            if (!f.isAfter(t0) && (e == null || e.isAfter(t0))) return x;
        }
        for (T x : list) {
            LocalDateTime f = from.apply(x), e = to.apply(x);
            if (f.isAfter(t0) && f.isBefore(t1) && !f.isAfter(now) && (e == null || e.isAfter(f))) return x;
        }
        return null;
    }

    private DayCharge billItem(Admission a, LocalDate d, String kind, String itemCode, List<String> warnings) {
        List<ClinicalItemCharge> lines = itemCharges.lines(itemCode);
        if (lines.isEmpty()) {
            warnings.add(a.getAdmissionNo() + " " + d + " item " + itemCode + " has no charge lines");
            return null;
        }
        DayCharge r = record(a, d, kind, "ITEM", itemCode, null);
        List<Charge> rows = charges.createAt(a.getPatientId(), a.getId(), lines.stream()
                .map(l -> line(a, l.getChargeType(), l.getChargeCode(), l.getQty(), r.getId())).toList(), chargeTime(a, d));
        return finish(r, rows);
    }

    /** 费用记在计费日：入科当天记入科时间，其余记当天 0 点（按当时有效的价格）。 */
    private static LocalDateTime chargeTime(Admission a, LocalDate d) {
        LocalDateTime t = d.atStartOfDay();
        return a.getWardInAt() != null && a.getWardInAt().isAfter(t) ? a.getWardInAt() : t;
    }

    private DayCharge record(Admission a, LocalDate d, String kind, String itemType, String itemCode, Long bedId) {
        DayCharge r = new DayCharge();
        r.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
        r.setAdmissionId(a.getId());
        r.setPatientId(a.getPatientId());
        r.setWardId(a.getWardId());
        r.setBillDate(d);
        r.setKind(kind);
        r.setItemType(itemType);
        r.setItemCode(itemCode);
        r.setBedId(bedId);
        r.setAmount(BigDecimal.ZERO);
        r.setStatus(DayCharge.CHARGED);
        days.insert(r);
        return r;
    }

    private DayCharge finish(DayCharge r, List<Charge> rows) {
        DayCharge x = days.selectById(r.getId());
        x.setAmount(rows.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        if (days.updateById(x) != 1) throw new BizException("error.concurrentUpdate");
        return x;
    }

    private static SettlementService.ChargeLine line(Admission a, String type, String code, BigDecimal qty, Long dayId) {
        return new SettlementService.ChargeLine(type, code, qty, a.getDeptId(), a.getWardId(), a.getDoctorId(),
                ChargeService.SOURCE_DAY, dayId, null);
    }

    private List<String> consultItems() {
        String v = params.get("ipd.dailyItems", "");
        return Arrays.stream(v.split("[,，]")).map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
    }
}

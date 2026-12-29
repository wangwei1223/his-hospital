package com.his.clinical;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.billing.ChargeService;
import com.his.billing.SettlementService;
import com.his.catalog.CatalogServices;
import com.his.catalog.ClinicalItem;
import com.his.catalog.ClinicalItemCharge;
import com.his.catalog.Frequency;
import com.his.catalog.ItemChargeService;
import com.his.clinical.IpOrderEntities.IpExec;
import com.his.clinical.IpOrderEntities.IpOrder;
import com.his.clinical.IpOrderEntities.IpOrderLog;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.ipd.AdmissionService;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.security.CurrentUser;
import com.his.system.service.ParamService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 医嘱执行（IPD-06）。
 * <ul>
 *   <li>拆分：长期医嘱按频次的默认执行时间每天生成执行记录（护士校对时生成当天剩余的；定时任务补当天、过了参数 ipd.execNextDayHour 生成次日的），
 *       临时医嘱一条；"必要时"医嘱由护士临时执行一次。成组医嘱同一时间共用一张瓶贴条码。</li>
 *   <li>执行：输液、注射必须先扫腕带（住院号）再扫瓶贴；扫码设备故障可填原因手工执行。其他类型勾选确认。</li>
 *   <li>计费：治疗在执行时、检验在采集时记账；检查在护士校对时发送 PACS 并记账；药品在药房发药时计费（第 5 步）。撤销执行时冲销。</li>
 * </ul>
 */
@Slf4j
@Service
public class InpatientExecService {
    private static final Set<String> IV_ROUTES = Set.of("IVGTT"), INJ_ROUTES = Set.of("IV", "IM", "H", "ID"),
            ORAL_ROUTES = Set.of("PO", "SL", "DECOCT", "MIX");
    static final Set<String> LAB_TYPES = Set.of("LAB", "PATH");

    private final IpOrderEntities.IpExecMapper execs;
    private final IpOrderEntities.IpOrderMapper orders;
    private final IpOrderEntities.IpOrderLogMapper logs;
    private final AdmissionService admissions;
    private final CatalogServices.FrequencyService frequencies;
    private final CatalogServices.ClinicalItemService items;
    private final CatalogServices.DrugService drugs;
    private final ItemChargeService itemCharges;
    private final ChargeService charges;
    private final ObjectProvider<RequestExamHook> exam;
    private final ObjectProvider<IpDispenseHook> dispense;
    private final StaffService staff;
    private final SeqService seq;
    private final ParamService params;
    private final TransactionTemplate tx;

    public InpatientExecService(IpOrderEntities.IpExecMapper execs, IpOrderEntities.IpOrderMapper orders, IpOrderEntities.IpOrderLogMapper logs,
                                AdmissionService admissions, CatalogServices.FrequencyService frequencies, CatalogServices.ClinicalItemService items,
                                CatalogServices.DrugService drugs,
                                ItemChargeService itemCharges, ChargeService charges, ObjectProvider<RequestExamHook> exam,
                                ObjectProvider<IpDispenseHook> dispense, StaffService staff,
                                SeqService seq, ParamService params, PlatformTransactionManager tm) {
        this.dispense = dispense;
        this.execs = execs; this.orders = orders; this.logs = logs; this.admissions = admissions; this.frequencies = frequencies;
        this.items = items; this.drugs = drugs; this.itemCharges = itemCharges; this.charges = charges; this.exam = exam; this.staff = staff; this.seq = seq;
        this.params = params; this.tx = new TransactionTemplate(tm);
    }

    // ------------------------------------------------------------------ 数据结构

    public record ExecVO(Long id, Long orderId, Long admissionId, Long groupId, String execType, LocalDateTime planAt, BigDecimal qty,
                         String barcode, boolean labelPrinted, String status, String execName, LocalDateTime execAt, boolean scanned,
                         String manualReason, String skipReason, String cancelReason, String undoReason, boolean charged,
                         String orderNo, String orderType, String category, String orderStatus, String itemCode, String itemName, String itemNameEn,
                         String spec, BigDecimal dose, String doseUnit, String route, String frequency, String unit, boolean skinTest,
                         String clinicalNote, String herbUsage, Integer herbDoses, String remark, String dispense) {}

    public record PatientExecs(AdmissionService.AdmissionVO admission, List<ExecVO> execs) {}

    /** 瓶贴：同组同一时间一张。 */
    public record InfusionLabel(String barcode, Long admissionId, LocalDateTime planAt, String route, String frequency, List<LabelItem> items) {}
    public record LabelItem(String name, String nameEn, String spec, BigDecimal dose, String doseUnit) {}
    public record SpecimenLabelVO(Long execId, Long admissionId, RequestExamHook.SpecimenLabel label) {}
    public record Labels(List<InfusionLabel> infusions, List<SpecimenLabelVO> specimens) {}

    /** 医嘱的执行概况（医嘱单"执行时间 / 执行人"、医生站显示）。 */
    public record ExecSummary(int pending, int done, LocalDateTime lastExecAt, String lastExecName) {}

    // ------------------------------------------------------------------ 医嘱生命周期（由医嘱服务调用，在其事务内）

    /** 护士校对后：生成执行记录；检查检验发往 LIS/PACS（检查同时记账）。 */
    void onVerified(List<IpOrder> list) {
        LocalDateTime now = LocalDateTime.now();
        boolean nextDay = now.getHour() >= params.getInt("ipd.execNextDayHour", 15);
        for (IpOrder o : list) {
            if (IpOrder.EXAM.equals(o.getCategory())) { sendExam(o); continue; }
            generate(o, now.toLocalDate());
            if (nextDay) generate(o, now.toLocalDate().plusDays(1));
        }
    }

    /** 医嘱停止生效（护士停止校对 / 自动停止）：取消停止时间以后的待执行记录。 */
    void onStopped(IpOrder o) {
        LocalDateTime at = o.getStopAt() == null ? LocalDateTime.now() : o.getStopAt();
        for (IpExec e : execs.selectList(new LambdaQueryWrapper<IpExec>().eq(IpExec::getOrderId, o.getId()).eq(IpExec::getStatus, IpExec.PENDING)
                .ge(IpExec::getPlanAt, at))) {
            e.setStatus(IpExec.CANCELLED);
            e.setCancelReason("STOP");
            update(e);
        }
    }

    /** 作废前检查：已执行的不能作废；检查检验撤销对方申请（已采集 / 已检查的不能撤销），检查费冲销。 */
    void beforeCancel(IpOrder o, String reason) {
        if (!IpOrder.VERIFIED.equals(o.getStatus()) && !IpOrder.COMPLETED.equals(o.getStatus())) return;
        long done = execs.selectCount(new LambdaQueryWrapper<IpExec>().eq(IpExec::getOrderId, o.getId()).eq(IpExec::getStatus, IpExec.DONE));
        if (done > 0) throw new BizException("ipo.executedCannotCancel", o.getItemName());
        if (IpOrder.EXAM.equals(o.getCategory())) {
            RequestExamHook hook = exam.getIfAvailable();
            if (hook != null) hook.revoke(o.getId(), reason);
            charges.reverse(ChargeService.SOURCE_IPO, o.getId(), null);
        }
    }

    /** 作废后：取消全部待执行记录。 */
    void onCancelled(IpOrder o) {
        for (IpExec e : execs.selectList(new LambdaQueryWrapper<IpExec>().eq(IpExec::getOrderId, o.getId())
                .in(IpExec::getStatus, IpExec.PENDING, IpExec.SKIPPED))) {
            e.setStatus(IpExec.CANCELLED);
            e.setCancelReason("CANCEL");
            update(e);
        }
    }

    /** 转出 / 出院前必须处理的执行记录：计划时间已到的，以及临时医嘱的（不论计划时间）。 */
    List<IpExec> mustHandle(Long admissionId, LocalDateTime at) {
        List<IpExec> list = execs.selectList(new LambdaQueryWrapper<IpExec>().eq(IpExec::getAdmissionId, admissionId)
                .eq(IpExec::getStatus, IpExec.PENDING).orderByAsc(IpExec::getPlanAt));
        if (list.isEmpty()) return list;
        Set<Long> temp = orders.selectByIds(list.stream().map(IpExec::getOrderId).distinct().toList()).stream()
                .filter(o -> IpOrder.TEMP.equals(o.getOrderType())).map(IpOrder::getId).collect(Collectors.toSet());
        return list.stream().filter(e -> !e.getPlanAt().isAfter(at) || temp.contains(e.getOrderId())).toList();
    }

    public Map<Long, ExecSummary> summaries(Collection<Long> orderIds) {
        if (orderIds.isEmpty()) return Map.of();
        Map<Long, List<IpExec>> by = execs.selectList(new LambdaQueryWrapper<IpExec>().in(IpExec::getOrderId, orderIds)
                .in(IpExec::getStatus, IpExec.PENDING, IpExec.DONE)).stream().collect(Collectors.groupingBy(IpExec::getOrderId));
        Map<Long, ExecSummary> m = new HashMap<>();
        by.forEach((id, list) -> {
            IpExec last = list.stream().filter(e -> IpExec.DONE.equals(e.getStatus())).max(Comparator.comparing(IpExec::getExecAt)).orElse(null);
            m.put(id, new ExecSummary((int) list.stream().filter(e -> IpExec.PENDING.equals(e.getStatus())).count(),
                    (int) list.stream().filter(e -> IpExec.DONE.equals(e.getStatus())).count(),
                    last == null ? null : last.getExecAt(), last == null ? null : last.getExecName()));
        });
        return m;
    }

    // ------------------------------------------------------------------ 拆分

    /** 执行类型；不需要护士执行的医嘱（护理等级、饮食、检查、无频次的长期嘱托）返回 null。 */
    String execType(IpOrder o) {
        String route = o.getRoute() == null ? "" : o.getRoute();   // Set.of(...).contains(null) 会抛异常
        return switch (o.getCategory()) {
            case IpOrder.DRUG -> IV_ROUTES.contains(route) ? IpExec.IV : INJ_ROUTES.contains(route) ? IpExec.INJ
                    : ORAL_ROUTES.contains(route) ? IpExec.ORAL : IpExec.DRUG;
            case IpOrder.HERBAL -> IpExec.ORAL;
            case IpOrder.TREAT -> IpExec.TREAT;
            case IpOrder.TEXT -> IpOrder.TEMP.equals(o.getOrderType()) || o.getFrequency() != null ? IpExec.TEXT : null;
            case IpOrder.EXAM -> {
                ClinicalItem it = items.findByCode(o.getItemCode());
                yield it != null && it.getRequestType() != null && LAB_TYPES.contains(it.getRequestType()) ? IpExec.LAB : null;
            }
            default -> null;
        };
    }

    /** 某天的计划执行时间。临时医嘱只有开始时间一次（与日期无关）。 */
    List<LocalDateTime> plans(IpOrder o, LocalDate day) {
        if (IpOrder.TEMP.equals(o.getOrderType())) return List.of(o.getStartAt().truncatedTo(ChronoUnit.MINUTES));
        Frequency f = o.getFrequency() == null ? null : frequencies.findByCode(o.getFrequency());
        if (f == null || f.getExecTimes() == null || f.getExecTimes().isBlank()) return List.of();
        int period = f.getPeriodDays() == null || f.getPeriodDays() < 1 ? 1 : f.getPeriodDays();
        if (period > 1 && ChronoUnit.DAYS.between(o.getStartAt().toLocalDate(), day) % period != 0) return List.of();
        List<LocalDateTime> out = new ArrayList<>();
        for (String t : f.getExecTimes().split(",")) {
            String s = t.trim();
            if (s.isEmpty()) continue;
            LocalDateTime p = "24:00".equals(s) ? day.plusDays(1).atStartOfDay() : day.atTime(LocalTime.parse(s.length() == 4 ? "0" + s : s));
            if (p.isBefore(o.getStartAt().truncatedTo(ChronoUnit.MINUTES))) continue;
            if (o.getStopAt() != null && !p.isBefore(o.getStopAt())) continue;
            out.add(p);
        }
        return out;
    }

    /** 生成某医嘱某天的执行记录（已有的跳过），返回新生成条数。 */
    int generate(IpOrder o, LocalDate day) {
        if (!Set.of(IpOrder.VERIFIED, IpOrder.STOP_PENDING).contains(o.getStatus())) return 0;
        String type = execType(o);
        if (type == null) return 0;
        List<LocalDateTime> plans = plans(o, day);
        if (plans.isEmpty()) return 0;
        if (IpOrder.TEMP.equals(o.getOrderType())
                && execs.selectCount(new LambdaQueryWrapper<IpExec>().eq(IpExec::getOrderId, o.getId())) > 0) return 0;
        Set<LocalDateTime> have = execs.selectList(new LambdaQueryWrapper<IpExec>().eq(IpExec::getOrderId, o.getId()).in(IpExec::getPlanAt, plans))
                .stream().map(IpExec::getPlanAt).collect(Collectors.toSet());
        int n = 0;
        for (LocalDateTime p : plans) {
            if (have.contains(p)) continue;
            insert(o, type, p);
            n++;
        }
        return n;
    }

    private IpExec insert(IpOrder o, String type, LocalDateTime planAt) {
        IpExec e = new IpExec();
        e.setId(IdWorker.getId());
        e.setOrderId(o.getId());
        e.setAdmissionId(o.getAdmissionId());
        e.setPatientId(o.getPatientId());
        e.setWardId(o.getWardId());
        e.setGroupId(o.getGroupId() == null ? o.getId() : o.getGroupId());
        e.setExecType(type);
        e.setPlanAt(planAt);
        e.setQty(IpOrder.TEMP.equals(o.getOrderType()) ? o.getQty() : IpOrder.DRUG.equals(o.getCategory()) ? o.getDose() : BigDecimal.ONE);
        e.setStatus(IpExec.PENDING);
        e.setLabelPrinted(0);
        e.setScanned(0);
        e.setCharged(0);
        if (IpExec.SCAN.contains(type)) {
            // 同组同一时间共用一张瓶贴
            IpExec mate = execs.selectOne(new LambdaQueryWrapper<IpExec>().eq(IpExec::getGroupId, e.getGroupId()).eq(IpExec::getPlanAt, planAt)
                    .isNotNull(IpExec::getBarcode).last("LIMIT 1"));
            e.setBarcode(mate != null ? mate.getBarcode() : seq.next("IP_EXEC_LABEL"));
        }
        execs.insert(e);
        return e;
    }

    /** 定时补生成：当天的，过了参数时间再生成次日的。 */
    @Scheduled(initialDelay = 30_000, fixedDelay = 600_000)
    public void job() {
        try {
            LocalDateTime now = LocalDateTime.now();
            boolean nextDay = now.getHour() >= params.getInt("ipd.execNextDayHour", 15);
            List<IpOrder> live = orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getOrderType, IpOrder.LONG)
                    .in(IpOrder::getStatus, IpOrder.VERIFIED, IpOrder.STOP_PENDING));
            int n = 0;
            for (IpOrder o : live) {
                Integer c = tx.execute(s -> generate(o, now.toLocalDate()) + (nextDay ? generate(o, now.toLocalDate().plusDays(1)) : 0));
                n += c == null ? 0 : c;
            }
            if (n > 0) log.info("生成医嘱执行记录 {} 条", n);
        } catch (RuntimeException e) {
            log.warn("生成医嘱执行记录失败：{}", e.getMessage());
        }
    }

    /** 立即补生成某病区当天（和次日）的执行记录：护士打开执行页时调用，不必等定时任务。 */
    public void ensureWard(Long wardId, LocalDate day) {
        LocalDate today = LocalDate.now();
        if (day.isBefore(today) || day.isAfter(today.plusDays(1))) return;
        if (day.isAfter(today) && LocalDateTime.now().getHour() < params.getInt("ipd.execNextDayHour", 15)) return;
        for (IpOrder o : orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getWardId, wardId).eq(IpOrder::getOrderType, IpOrder.LONG)
                .in(IpOrder::getStatus, IpOrder.VERIFIED, IpOrder.STOP_PENDING))) {
            try { generate(o, day); } catch (org.springframework.dao.DuplicateKeyException e) { /* 定时任务同时生成，忽略 */ }
        }
    }

    /** 领药前补生成某病区某天（今天或明天，不受 ipd.execNextDayHour 限制）的长期医嘱执行记录。 */
    public void prepareDay(Long wardId, LocalDate day) {
        LocalDate today = LocalDate.now();
        if (day.isBefore(today) || day.isAfter(today.plusDays(1))) return;
        for (IpOrder o : orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getWardId, wardId).eq(IpOrder::getOrderType, IpOrder.LONG)
                .in(IpOrder::getStatus, IpOrder.VERIFIED, IpOrder.STOP_PENDING).in(IpOrder::getCategory, IpOrder.DRUG, IpOrder.HERBAL))) {
            try { generate(o, day); } catch (org.springframework.dao.DuplicateKeyException ex) { /* 定时任务同时生成，忽略 */ }
        }
    }

    // ------------------------------------------------------------------ 查询

    /** 病区某天的执行记录（按床号、时间）。types 为空 = 全部；status：PENDING / DONE / ALL。admissionId 不为空时只看该患者。 */
    public List<PatientExecs> list(Long wardId, Long admissionId, LocalDate date, Collection<String> types, String status) {
        LocalDate d = date == null ? LocalDate.now() : date;
        LambdaQueryWrapper<IpExec> w = new LambdaQueryWrapper<IpExec>().ne(IpExec::getStatus, IpExec.CANCELLED);
        if (admissionId != null) {
            admissions.orderContext(admissionId);
            w.eq(IpExec::getAdmissionId, admissionId);
        } else {
            admissions.checkWardAccess(wardId);
            ensureWard(wardId, d);
            w.eq(IpExec::getWardId, wardId);
        }
        // 当天的，以及之前还没执行的（逾期）
        w.lt(IpExec::getPlanAt, d.plusDays(1).atStartOfDay());
        if ("PENDING".equals(status)) w.eq(IpExec::getStatus, IpExec.PENDING).ge(IpExec::getPlanAt, d.minusDays(1).atStartOfDay());
        else {
            w.ge(IpExec::getPlanAt, d.atStartOfDay());
            if ("DONE".equals(status)) w.in(IpExec::getStatus, IpExec.DONE, IpExec.SKIPPED);
        }
        if (types != null && !types.isEmpty()) w.in(IpExec::getExecType, types);
        return group(execs.selectList(w));
    }

    /** 扫腕带：该患者今天（含逾期）的待执行记录。 */
    public PatientExecs byWristband(String code) {
        AdmissionService.OrderContext ctx = admissions.orderContextByNo(code);
        if (ctx == null) throw new BizException("ipe.wristbandNotFound", String.valueOf(code));
        if (!ctx.inWard()) throw new BizException("ipe.notInWard", ctx.admissionNo());
        LocalDate d = LocalDate.now();
        List<IpExec> list = execs.selectList(new LambdaQueryWrapper<IpExec>().eq(IpExec::getAdmissionId, ctx.id()).eq(IpExec::getStatus, IpExec.PENDING)
                .ge(IpExec::getPlanAt, d.minusDays(1).atStartOfDay()).lt(IpExec::getPlanAt, d.plusDays(1).atStartOfDay()));
        List<PatientExecs> g = group(list);
        return g.isEmpty() ? new PatientExecs(admissions.view(ctx.id()), List.of()) : g.getFirst();
    }

    // ------------------------------------------------------------------ 执行

    /** 扫码执行：admissionId 来自扫过的腕带；瓶贴须属于该患者。同一瓶贴（成组）一起执行。 */
    @Transactional
    public List<ExecVO> scan(Long admissionId, String barcode) {
        String code = barcode == null ? "" : barcode.trim();
        List<IpExec> list = execs.selectList(new LambdaQueryWrapper<IpExec>().eq(IpExec::getBarcode, code).ne(IpExec::getStatus, IpExec.CANCELLED));
        if (list.isEmpty()) throw new BizException("ipe.labelNotFound", code);
        IpExec f = list.getFirst();
        if (!f.getAdmissionId().equals(admissionId)) {
            AdmissionService.AdmissionVO other = admissions.view(f.getAdmissionId());
            throw new BizException("ipe.patientMismatch", other.bedNo() == null ? "-" : other.bedNo(), other.patientName());
        }
        if (!admissions.orderContext(admissionId).inWard()) throw new BizException("ipe.notInWard", f.getBarcode());
        List<IpExec> pending = list.stream().filter(e -> IpExec.PENDING.equals(e.getStatus())).toList();
        if (pending.isEmpty()) throw new BizException("ipe.alreadyDone", code);
        Staff me = me();
        LocalDateTime now = LocalDateTime.now();
        for (IpExec e : pending) execute(e, me, now, true, null);
        return toVOs(pending.stream().map(e -> execs.selectById(e.getId())).toList());
    }

    /** 手工执行（勾选确认）。输液、注射须填写不能扫码的原因。 */
    @Transactional
    public List<ExecVO> done(List<Long> ids, String reason) {
        List<IpExec> list = expand(ids);
        String r = trim(reason, 200);
        for (IpExec e : list) {
            AdmissionService.OrderContext ctx = admissions.orderContext(e.getAdmissionId());
            if (!ctx.inWard()) throw new BizException("ipe.notInWard", ctx.admissionNo());
            if (!IpExec.PENDING.equals(e.getStatus())) throw new BizException("ipe.notPending");
            if (e.scanRequired() && r == null) throw new BizException("ipe.scanRequired");
        }
        Staff me = me();
        LocalDateTime now = LocalDateTime.now();
        for (IpExec e : list) execute(e, me, now, false, e.scanRequired() ? r : null);
        return toVOs(list.stream().map(e -> execs.selectById(e.getId())).toList());
    }

    /** 未执行（患者拒绝、外出、禁食等），不计费。 */
    @Transactional
    public List<ExecVO> skip(List<Long> ids, String reason) {
        String r = trim(reason, 200);
        if (r == null) throw new BizException("ipo.reasonRequired");
        List<IpExec> list = expand(ids);
        for (IpExec e : list) {
            admissions.orderContext(e.getAdmissionId());
            if (!IpExec.PENDING.equals(e.getStatus())) throw new BizException("ipe.notPending");
        }
        Staff me = me();
        LocalDateTime now = LocalDateTime.now();
        for (IpExec e : list) {
            e.setStatus(IpExec.SKIPPED);
            e.setSkipReason(r);
            e.setExecBy(me.getId());
            e.setExecName(me.getName());
            e.setExecAt(now);
            update(e);
        }
        return toVOs(list.stream().map(e -> execs.selectById(e.getId())).toList());
    }

    /** 撤销执行 / 未执行，回到待执行；已记账的冲销。检验标本已送检的不能撤销。 */
    @Transactional
    public List<ExecVO> undo(List<Long> ids, String reason) {
        String r = trim(reason, 200);
        if (r == null) throw new BizException("ipo.reasonRequired");
        List<IpExec> list = expand(ids);
        int hours = params.getInt("ipd.execUndoHours", 24);
        LocalDateTime now = LocalDateTime.now();
        for (IpExec e : list) {
            admissions.orderContext(e.getAdmissionId());
            if (!Set.of(IpExec.DONE, IpExec.SKIPPED).contains(e.getStatus())) throw new BizException("ipe.notUndoable");
            if (IpExec.LAB.equals(e.getExecType()) && IpExec.DONE.equals(e.getStatus())) throw new BizException("ipe.labCannotUndo");
            if (e.getExecAt() != null && e.getExecAt().isBefore(now.minusHours(hours))) throw new BizException("ipe.undoExpired", hours);
            IpOrder o = orders.selectById(e.getOrderId());
            if (o == null || IpOrder.CANCELLED.equals(o.getStatus())) throw new BizException("ipe.notUndoable");
        }
        for (IpExec e : list) {
            if (Integer.valueOf(1).equals(e.getCharged())) charges.reverse(ChargeService.SOURCE_IPO, e.getOrderId(), e.getId());
            boolean wasDone = IpExec.DONE.equals(e.getStatus());
            e.setStatus(IpExec.PENDING);
            e.setExecBy(null); e.setExecName(null); e.setExecAt(null); e.setScanned(0); e.setManualReason(null); e.setSkipReason(null);
            e.setCharged(0);
            e.setUndoReason(r);
            update(e);
            IpOrder o = orders.selectById(e.getOrderId());
            if (wasDone && IpOrder.COMPLETED.equals(o.getStatus())) {
                o.setStatus(IpOrder.VERIFIED);
                updateOrder(o);
                log(o, "UNDO_EXEC", r);
            }
        }
        return toVOs(list.stream().map(e -> execs.selectById(e.getId())).toList());
    }

    /** "必要时"长期医嘱临时执行一次：生成一条现在的执行记录。 */
    @Transactional
    public ExecVO prn(Long orderId) {
        IpOrder o = orders.selectById(orderId);
        if (o == null) throw BizException.notFound("order");
        admissions.orderContext(o.getAdmissionId());
        String type = execType(o);
        Frequency f = o.getFrequency() == null ? null : frequencies.findByCode(o.getFrequency());
        boolean prn = f == null || f.getExecTimes() == null || f.getExecTimes().isBlank();
        if (!IpOrder.LONG.equals(o.getOrderType()) || !Set.of(IpOrder.VERIFIED, IpOrder.STOP_PENDING).contains(o.getStatus()) || type == null || !prn)
            throw new BizException("ipe.notPrn");
        return toVOs(List.of(insert(o, type, LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)))).getFirst();
    }

    /** 打印瓶贴 / 标本条码（标记已打印；标本首次打印分配条码号）。 */
    @Transactional
    public Labels labels(List<Long> ids) {
        List<IpExec> list = expand(ids);
        List<InfusionLabel> inf = new ArrayList<>();
        List<SpecimenLabelVO> spe = new ArrayList<>();
        Map<Long, IpOrder> om = orderMap(list);
        Map<String, List<IpExec>> byCode = new LinkedHashMap<>();
        for (IpExec e : list) {
            admissions.orderContext(e.getAdmissionId());
            if (e.getBarcode() != null) byCode.computeIfAbsent(e.getBarcode(), k -> new ArrayList<>()).add(e);
        }
        byCode.forEach((code, es) -> {
            IpOrder f = om.get(es.getFirst().getOrderId());
            inf.add(new InfusionLabel(code, es.getFirst().getAdmissionId(), es.getFirst().getPlanAt(), f.getRoute(), f.getFrequency(),
                    es.stream().map(e -> om.get(e.getOrderId())).map(o -> new LabelItem(o.getItemName(), nameEn(o, null, null), o.getSpec(), o.getDose(), o.getDoseUnit())).toList()));
            es.forEach(e -> { if (!Integer.valueOf(1).equals(e.getLabelPrinted())) { e.setLabelPrinted(1); update(e); } });
        });
        List<IpExec> labs = list.stream().filter(e -> IpExec.LAB.equals(e.getExecType())).toList();
        if (!labs.isEmpty()) {
            RequestExamHook hook = exam.getIfAvailable();
            if (hook != null) {
                Map<Long, RequestExamHook.SpecimenLabel> lm = hook.labels(labs.stream().map(IpExec::getOrderId).toList()).stream()
                        .collect(Collectors.toMap(RequestExamHook.SpecimenLabel::requestId, Function.identity(), (a, b) -> a));
                for (IpExec e : labs) {
                    RequestExamHook.SpecimenLabel l = lm.get(e.getOrderId());
                    if (l != null) spe.add(new SpecimenLabelVO(e.getId(), e.getAdmissionId(), l));
                    if (!Integer.valueOf(1).equals(e.getLabelPrinted())) { e.setLabelPrinted(1); update(e); }
                }
            }
        }
        return new Labels(inf, spe);
    }

    // ------------------------------------------------------------------ 内部

    private void execute(IpExec e, Staff me, LocalDateTime now, boolean scanned, String manualReason) {
        IpOrder o = orders.selectById(e.getOrderId());
        if (o == null || !Set.of(IpOrder.VERIFIED, IpOrder.STOP_PENDING).contains(o.getStatus())) throw new BizException("ipe.orderNotActive", o == null ? "" : o.getItemName());
        // 药品须已发药；临时"立即"医嘱可先用病区备用药执行，之后照常领药
        if (o.drug() && !"ST".equals(o.getFrequency())) {
            IpDispenseHook hook = dispense.getIfAvailable();
            if (hook != null && !IpDispenseHook.DISPENSED.equals(hook.states(List.of(e.getId())).get(e.getId())))
                throw new BizException("ipe.notDispensed", o.getItemName());
        }
        if (IpExec.LAB.equals(e.getExecType())) {
            RequestExamHook hook = exam.getIfAvailable();
            if (hook != null) hook.collect(o.getId());
        }
        e.setStatus(IpExec.DONE);
        e.setExecBy(me.getId());
        e.setExecName(me.getName());
        e.setExecAt(now);
        e.setScanned(scanned ? 1 : 0);
        e.setManualReason(manualReason);
        e.setUndoReason(null);
        if (IpExec.TREAT.equals(e.getExecType()) || IpExec.LAB.equals(e.getExecType())) {
            charge(o, e.getId(), IpOrder.TEMP.equals(o.getOrderType()) && o.getQty() != null ? o.getQty() : BigDecimal.ONE);
            e.setCharged(1);
        }
        update(e);
        // 临时医嘱执行即完成
        if (IpOrder.TEMP.equals(o.getOrderType()) && IpOrder.VERIFIED.equals(o.getStatus())) {
            o.setStatus(IpOrder.COMPLETED);
            updateOrder(o);
            log(o, "EXECUTE", null);
        }
    }

    /** 检查：建执行单并发送 PACS（不缴费），按数量记账；检验：建执行单待采集，生成采集执行记录。 */
    private void sendExam(IpOrder o) {
        ClinicalItem it = items.findByCode(o.getItemCode());
        if (it == null) throw new BizException("catalog.codeNotFound", o.getItemCode());
        RequestExamHook hook = exam.getIfAvailable();
        if (hook != null && hook.handles(it.getRequestType())) {
            AdmissionService.AdmissionVO a = admissions.view(o.getAdmissionId());
            hook.submitted(new RequestExamHook.RequestInfo(o.getId(), o.getOrderNo(), it.getRequestType(), "IPD", o.getAdmissionId(), a.admissionNo(),
                    o.getPatientId(), o.getDeptId(), o.getDoctorId(), o.getDoctorName(), o.getExecDeptId(), it.getSpecimen(), o.getClinicalNote(),
                    a.diagName(), List.of(new RequestExamHook.ItemInfo(o.getId(), it.getCode(), it.getName(), it.getNameEn()))));
            hook.released(o.getId());
        }
        if (it.getRequestType() != null && LAB_TYPES.contains(it.getRequestType())) {
            if (execs.selectCount(new LambdaQueryWrapper<IpExec>().eq(IpExec::getOrderId, o.getId())) == 0)
                insert(o, IpExec.LAB, o.getStartAt().truncatedTo(ChronoUnit.MINUTES));
        } else {
            charge(o, null, o.getQty() == null ? BigDecimal.ONE : o.getQty());
        }
    }

    private void charge(IpOrder o, Long execId, BigDecimal times) {
        List<ClinicalItemCharge> lines = itemCharges.lines(o.getItemCode());
        if (lines.isEmpty()) throw new BizException("clinic.itemNoCharge", o.getItemName());
        charges.create(o.getPatientId(), o.getAdmissionId(), lines.stream().map(l -> new SettlementService.ChargeLine(l.getChargeType(), l.getChargeCode(),
                l.getQty().multiply(times), o.getDeptId(), o.getExecDeptId(), o.getDoctorId(), ChargeService.SOURCE_IPO, o.getId(), execId)).toList());
    }

    /** 按 id 取执行记录，扫码类型带上同一瓶贴的其他记录。 */
    private List<IpExec> expand(List<Long> ids) {
        if (ids == null || ids.isEmpty()) throw new BizException("ipe.empty");
        Map<Long, IpExec> out = new LinkedHashMap<>();
        for (IpExec e : execs.selectByIds(new LinkedHashSet<>(ids))) {
            if (e.getBarcode() == null) out.putIfAbsent(e.getId(), e);
            else execs.selectList(new LambdaQueryWrapper<IpExec>().eq(IpExec::getBarcode, e.getBarcode()).eq(IpExec::getStatus, e.getStatus()))
                    .forEach(m -> out.putIfAbsent(m.getId(), m));
        }
        if (out.isEmpty()) throw BizException.notFound("exec");
        return new ArrayList<>(out.values());
    }

    private List<PatientExecs> group(List<IpExec> list) {
        if (list.isEmpty()) return List.of();
        Set<Long> admIds = list.stream().map(IpExec::getAdmissionId).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, AdmissionService.AdmissionVO> adm = admissions.views(admIds).stream()
                .collect(Collectors.toMap(AdmissionService.AdmissionVO::id, Function.identity()));
        Map<Long, List<ExecVO>> by = toVOs(list).stream().collect(Collectors.groupingBy(ExecVO::admissionId, LinkedHashMap::new, Collectors.toList()));
        List<PatientExecs> out = new ArrayList<>();
        by.forEach((id, es) -> { if (adm.containsKey(id)) out.add(new PatientExecs(adm.get(id), es)); });
        out.sort(Comparator.comparing((PatientExecs p) -> p.admission().bedNo() == null ? "~" : String.format("%6s", p.admission().bedNo())));
        return out;
    }

    private Map<Long, IpOrder> orderMap(List<IpExec> list) {
        Set<Long> ids = list.stream().map(IpExec::getOrderId).collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of() : orders.selectByIds(ids).stream().collect(Collectors.toMap(IpOrder::getId, Function.identity()));
    }

    /** 英文名：药品取药品目录，诊疗项目取诊疗目录（护理饮食嘱托没有）。 */
    private String nameEn(IpOrder o, Map<String, com.his.catalog.Drug> dm, Map<String, ClinicalItem> im) {
        if (o.getItemCode() == null) return null;
        if (IpOrder.DRUG.equals(o.getCategory())) {
            com.his.catalog.Drug d = dm != null ? dm.get(o.getItemCode()) : drugs.mapByCodes(List.of(o.getItemCode())).get(o.getItemCode());
            return d == null ? null : d.getNameEn();
        }
        if (Set.of(IpOrder.TREAT, IpOrder.EXAM).contains(o.getCategory())) {
            ClinicalItem c = im != null ? im.get(o.getItemCode()) : items.findByCode(o.getItemCode());
            return c == null ? null : c.getNameEn();
        }
        return null;
    }

    List<ExecVO> toVOs(List<IpExec> list) {
        Map<Long, IpOrder> om = orderMap(list);
        Map<String, com.his.catalog.Drug> dm = drugs.mapByCodes(om.values().stream().filter(o -> IpOrder.DRUG.equals(o.getCategory()) && o.getItemCode() != null)
                .map(IpOrder::getItemCode).distinct().toList());
        Map<String, ClinicalItem> im = items.mapByCodes(om.values().stream().filter(o -> Set.of(IpOrder.TREAT, IpOrder.EXAM).contains(o.getCategory())
                && o.getItemCode() != null).map(IpOrder::getItemCode).distinct().toList());
        IpDispenseHook hook = dispense.getIfAvailable();
        List<Long> drugExecs = list.stream().filter(e -> { IpOrder o = om.get(e.getOrderId()); return o != null && o.drug(); }).map(IpExec::getId).toList();
        Map<Long, String> ds = hook == null || drugExecs.isEmpty() ? Map.of() : hook.states(drugExecs);
        List<IpExec> sorted = new ArrayList<>(list);
        sorted.sort(Comparator.comparing(IpExec::getPlanAt).thenComparing(IpExec::getGroupId).thenComparing(e -> {
            IpOrder o = om.get(e.getOrderId());
            return o == null || o.getSortNo() == null ? 0 : o.getSortNo();
        }));
        return sorted.stream().map(e -> {
            IpOrder o = om.get(e.getOrderId());
            return new ExecVO(e.getId(), e.getOrderId(), e.getAdmissionId(), e.getGroupId(), e.getExecType(), e.getPlanAt(), e.getQty(), e.getBarcode(),
                    Integer.valueOf(1).equals(e.getLabelPrinted()), e.getStatus(), e.getExecName(), e.getExecAt(), Integer.valueOf(1).equals(e.getScanned()),
                    e.getManualReason(), e.getSkipReason(), e.getCancelReason(), e.getUndoReason(), Integer.valueOf(1).equals(e.getCharged()),
                    o.getOrderNo(), o.getOrderType(), o.getCategory(), o.getStatus(), o.getItemCode(), o.getItemName(), nameEn(o, dm, im), o.getSpec(), o.getDose(),
                    o.getDoseUnit(), o.getRoute(), o.getFrequency(), o.getUnit(), Integer.valueOf(1).equals(o.getSkinTest()), o.getClinicalNote(),
                    o.getHerbUsage(), o.getHerbDoses(), o.getRemark(), ds.get(e.getId()));
        }).toList();
    }

    private void update(IpExec e) {
        if (execs.updateById(e) != 1) throw new BizException("error.concurrentUpdate");
    }

    private void updateOrder(IpOrder o) {
        if (orders.updateById(o) != 1) throw new BizException("error.concurrentUpdate");
    }

    private void log(IpOrder o, String action, String comment) {
        IpOrderLog l = new IpOrderLog();
        l.setOrderId(o.getId());
        l.setAction(action);
        var u = CurrentUser.getOrNull();
        if (u != null && u.staffId() != null) {
            l.setOperatorId(u.staffId());
            l.setOperatorName(staff.get(u.staffId()).getName());
        }
        l.setComment(trim(comment, 500));
        logs.insert(l);
    }

    private Staff me() {
        Long sid = CurrentUser.get().staffId();
        if (sid == null) throw new BizException(HttpStatus.FORBIDDEN, "opd.notDoctor");
        Staff s = staff.get(sid);
        staff.requireLicensed(s);
        return s;
    }

    private static String trim(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        return t.length() > max ? t.substring(0, max) : t;
    }
}

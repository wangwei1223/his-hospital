package com.his.clinical;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.catalog.CatalogServices;
import com.his.catalog.ClinicalItem;
import com.his.catalog.Drug;
import com.his.catalog.Frequency;
import com.his.catalog.ItemChargeService;
import com.his.clinical.ClinicService.AlertRecord;
import com.his.clinical.ClinicalEntities.InteractionRule;
import com.his.clinical.IpOrderEntities.IpOrder;
import com.his.clinical.IpOrderEntities.IpOrderHerb;
import com.his.clinical.IpOrderEntities.IpOrderLog;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.dict.DictItem;
import com.his.dict.DictService;
import com.his.ipd.AdmissionService;
import com.his.ipd.AdmissionService.OrderContext;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.patient.Patient;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.system.service.ParamService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 住院医嘱（IPD-04）与医嘱审核校对（IPD-05）。
 * <p>
 * 流程：医生开立（草稿）→ 下达（合理用药检查）→ 药品医嘱由药房药师审核 → 护士校对 → 执行（第 3 步）。
 * 药师 / 护士可退回，退回的医嘱医生修改后重新下达；长期医嘱停止须护士校对；作废只允许在执行前。
 * 成组药品（同组输液）的审核、校对、退回、停止、作废都按整组处理。
 */
@Service
public class InpatientOrderService {
    private static final Set<String> WESTERN = Set.of("WESTERN", "PATENT");
    private static final Set<String> HERB_FORMS = Set.of("HERB_PIECE", "HERB_GRANULE");
    private static final Set<String> TREAT_TYPES = Set.of("TREAT", "CONSULT");
    private static final Set<String> EXAM_TYPES = Set.of("LAB", "EXAM", "PATH");
    private static final String ST = "ST";
    /** 医生可以修改的状态。 */
    private static final Set<String> EDITABLE = Set.of(IpOrder.DRAFT, IpOrder.REJECTED);

    private final IpOrderEntities.IpOrderMapper orders;
    private final IpOrderEntities.IpOrderHerbMapper herbs;
    private final IpOrderEntities.IpOrderLogMapper logs;
    private final ClinicalEntities.InteractionMapper interactions;
    private final AdmissionService admissions;
    private final PatientService patients;
    private final CatalogServices.DrugService drugs;
    private final CatalogServices.ClinicalItemService items;
    private final CatalogServices.FrequencyService frequencies;
    private final ItemChargeService itemCharges;
    private final ClinicService clinic;
    private final DictService dict;
    private final StaffService staff;
    private final DeptService depts;
    private final ParamService params;
    private final SeqService seq;
    private final JsonMapper json;
    private final InpatientExecService exec;
    private final ObjectProvider<RequestExamHook> exam;
    private final com.his.ipd.DailyBillingService daily;

    public InpatientOrderService(IpOrderEntities.IpOrderMapper orders, IpOrderEntities.IpOrderHerbMapper herbs,
                                 IpOrderEntities.IpOrderLogMapper logs, ClinicalEntities.InteractionMapper interactions,
                                 AdmissionService admissions, PatientService patients, CatalogServices.DrugService drugs,
                                 CatalogServices.ClinicalItemService items, CatalogServices.FrequencyService frequencies,
                                 ItemChargeService itemCharges, ClinicService clinic, DictService dict, StaffService staff,
                                 DeptService depts, ParamService params, SeqService seq, JsonMapper json,
                                 InpatientExecService exec, ObjectProvider<RequestExamHook> exam,
                                 com.his.ipd.DailyBillingService daily) {
        this.orders = orders; this.herbs = herbs; this.logs = logs; this.interactions = interactions; this.admissions = admissions;
        this.patients = patients; this.drugs = drugs; this.items = items; this.frequencies = frequencies; this.itemCharges = itemCharges;
        this.clinic = clinic; this.dict = dict; this.staff = staff; this.depts = depts; this.params = params; this.seq = seq;
        this.json = json; this.exec = exec; this.exam = exam; this.daily = daily;
    }

    // ------------------------------------------------------------------ 数据结构

    public record HerbForm(String drugCode, BigDecimal dose, String decoctMethod, String remark) {}

    /** 一条医嘱。groupNo：同一批里组号相同的药品医嘱成组（输液等）。content：嘱托内容。 */
    public record OrderForm(String orderType, String category, Integer groupNo, String itemCode, String content, BigDecimal dose,
                            String route, String frequency, BigDecimal qty, Integer days, LocalDateTime startAt, String clinicalNote,
                            Long execDeptId, String herbForm, Integer herbDoses, String decoction, String herbFrequency, String herbUsage,
                            List<HerbForm> herbs, String remark, Long targetDeptId, Long targetWardId, String dischargeWay) {}

    public record HerbVO(String drugCode, String drugName, String drugNameEn, String spec, BigDecimal dose, String unit, BigDecimal qty,
                         String decoctMethod, String remark) {}

    public record OrderVO(Long id, String orderNo, Long admissionId, Long patientId, String orderType, String category, Long groupId,
                          Integer sortNo, String itemCode, String itemName, String itemNameEn, String spec, BigDecimal dose, String doseUnit,
                          String route, String frequency, BigDecimal qty, String unit, Integer days, String herbForm, Integer herbDoses,
                          String decoction, String herbFrequency, String herbUsage, List<HerbVO> herbs, boolean skinTest, String abxLevel,
                          Long execDeptId, String execDeptName, String execDeptNameEn, String clinicalNote, LocalDateTime startAt,
                          LocalDateTime stopAt, String status, String pharmStatus, boolean pharmPost, String pharmName, LocalDateTime pharmAt,
                          String pharmComment, Long doctorId, String doctorName, LocalDateTime submittedAt, String verifiedName,
                          LocalDateTime verifiedAt, String rejectSource, String rejectReason, String rejectedName, LocalDateTime rejectedAt,
                          String stopName, LocalDateTime stopRequestedAt, String stopReason, String stopVerifiedName,
                          LocalDateTime stopVerifiedAt, String cancelName, LocalDateTime cancelledAt, String cancelReason,
                          List<AlertRecord> alerts, int revision, String remark, boolean verifiable,
                          Long examOrderId, String examType, String examStatus, String examBarcode, boolean examCritical, int execPending, int execDone,
                          LocalDateTime lastExecAt, String lastExecName,
                          Long targetDeptId, String targetDeptName, String targetDeptNameEn, Long targetWardId, String targetWardName,
                          String targetWardNameEn, String dischargeWay) {}

    public record SubmitForm(List<Long> ids, Map<String, String> reasons, Boolean confirmed) {}
    public record SubmitResult(boolean ok, List<DrugRules.Alert> alerts, List<OrderVO> orders) {}
    public record CheckResult(List<DrugRules.Alert> alerts) {}
    public record StopForm(LocalDateTime stopAt, String reason) {}
    public record IdsForm(List<Long> ids, String reason) {}
    public record ReviewForm(List<Long> ids, Boolean ok, String comment) {}
    public record LogVO(Long id, String action, String operatorName, String comment, LocalDateTime at) {}

    /** 护士校对 / 药师审核列表：按患者分组。 */
    public record PatientOrders(AdmissionService.AdmissionVO admission, List<OrderVO> orders, List<OrderVO> stops, int waitingPharm) {}

    /** 可开立的诊疗项目（治疗 / 护理 / 检查检验），带当前价格。 */
    public record ItemOption(String code, String name, String nameEn, String category, String requestType, String unit,
                             Long execDeptId, BigDecimal price) {}

    // ------------------------------------------------------------------ 查询

    /** 医嘱列表。view：ACTIVE 当前（草稿、待审核校对、执行中、停止待校对、已退回，以及 24 小时内完成 / 停止 / 作废的）；ALL 全部。 */
    public List<OrderVO> list(Long admissionId, String view) {
        admissions.orderContext(admissionId);
        LambdaQueryWrapper<IpOrder> w = new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getAdmissionId, admissionId);
        if (!"ALL".equals(view)) {
            LocalDateTime since = LocalDateTime.now().minusHours(24);
            w.and(x -> x.in(IpOrder::getStatus, IpOrder.DRAFT, IpOrder.SUBMITTED, IpOrder.VERIFIED, IpOrder.STOP_PENDING, IpOrder.REJECTED)
                    .or().ge(IpOrder::getUpdatedAt, since));
        }
        return toVOs(sorted(orders.selectList(w)), false);
    }

    public List<LogVO> logs(Long orderId) {
        IpOrder o = get(orderId);
        admissions.orderContext(o.getAdmissionId());
        return logs.selectList(new LambdaQueryWrapper<IpOrderLog>().eq(IpOrderLog::getOrderId, orderId).orderByAsc(IpOrderLog::getCreatedAt)
                        .orderByAsc(IpOrderLog::getId))
                .stream().map(l -> new LogVO(l.getId(), l.getAction(), l.getOperatorName(), l.getComment(), l.getCreatedAt())).toList();
    }

    /** 治疗 / 护理等级 / 检查检验可选项目。 */
    public List<ItemOption> itemOptions(String category, String keyword) {
        Set<String> types = switch (category == null ? "" : category) {
            case IpOrder.TREAT -> TREAT_TYPES;
            case IpOrder.NURSING -> Set.of("NURSING");
            case IpOrder.EXAM -> EXAM_TYPES;
            default -> throw new BizException("error.validation", "category");
        };
        Set<String> daily = dailyItems();
        List<ClinicalItem> list = items.options(keyword, 50, w -> w.in("request_type", types).eq("for_inpatient", 1)).stream()
                .filter(i -> !daily.contains(i.getCode())).limit(30).toList();
        Map<String, BigDecimal> price = itemCharges.currentTotals(list.stream().map(ClinicalItem::getCode).toList());
        return list.stream().map(i -> new ItemOption(i.getCode(), i.getName(), i.getNameEn(), i.getCategory(), i.getRequestType(),
                i.getUnit(), i.getExecDeptId(), price.get(i.getCode()))).toList();
    }

    // ------------------------------------------------------------------ 医生：开立、修改、下达、停止、作废

    @Transactional
    public List<OrderVO> create(Long admissionId, List<OrderForm> forms) {
        OrderContext ctx = writable(admissionId);
        Staff me = me();
        if (forms == null || forms.isEmpty()) throw new BizException("ipo.empty");
        if (forms.size() > 50) throw new BizException("ipo.tooMany", 50);
        int sort = nextSort(admissionId);
        Map<Integer, Long> groupLeader = new HashMap<>();
        List<IpOrder> created = new ArrayList<>();
        for (OrderForm f : forms) {
            IpOrder o = new IpOrder();
            o.setId(IdWorker.getId());
            o.setOrderNo(seq.next("IP_ORDER_NO"));
            o.setAdmissionId(ctx.id());
            o.setPatientId(ctx.patientId());
            o.setDeptId(ctx.deptId());
            o.setWardId(ctx.wardId());
            o.setSortNo(sort++);
            o.setStatus(IpOrder.DRAFT);
            o.setRevision(0);
            o.setPharmPost(0);
            o.setDoctorId(me.getId());
            o.setDoctorName(me.getName());
            List<IpOrderHerb> hs = apply(o, f, ctx);
            if (f.groupNo() != null && f.groupNo() > 0) {
                if (!IpOrder.DRUG.equals(o.getCategory())) throw new BizException("ipo.groupDrugOnly");
                o.setGroupId(groupLeader.computeIfAbsent(f.groupNo(), k -> o.getId()));
            }
            orders.insert(o);
            saveHerbs(o, hs);
            created.add(o);
        }
        created.stream().map(IpOrder::getGroupId).filter(Objects::nonNull).distinct().forEach(g -> checkGroup(group(g)));
        return toVOs(created, false);
    }

    /** 修改草稿或已退回的医嘱；退回的改完回到草稿（修改次数 + 1，记录修改），需重新下达。成组医嘱的频次、途径、开始时间同步到全组。 */
    @Transactional
    public OrderVO update(Long id, OrderForm f) {
        IpOrder o = get(id);
        OrderContext ctx = writable(o.getAdmissionId());
        me();
        if (!EDITABLE.contains(o.getStatus())) throw new BizException("ipo.notEditable");
        if (!Objects.equals(o.getCategory(), f.category())) throw new BizException("ipo.categoryFixed");
        boolean wasRejected = IpOrder.REJECTED.equals(o.getStatus());
        String before = summary(o);
        List<IpOrderHerb> hs = apply(o, f, ctx);
        if (wasRejected) {
            o.setStatus(IpOrder.DRAFT);
            o.setRevision(o.getRevision() + 1);
            o.setPharmStatus(null);
        }
        update(o);
        herbs.delete(new LambdaQueryWrapper<IpOrderHerb>().eq(IpOrderHerb::getOrderId, o.getId()));
        saveHerbs(o, hs);
        if (o.getGroupId() != null) {
            for (IpOrder m : group(o.getGroupId())) {
                if (m.getId().equals(o.getId()) || !EDITABLE.contains(m.getStatus())) continue;
                m.setOrderType(o.getOrderType());
                m.setFrequency(o.getFrequency());
                m.setRoute(o.getRoute());
                m.setStartAt(o.getStartAt());
                if (IpOrder.REJECTED.equals(m.getStatus())) { m.setStatus(IpOrder.DRAFT); m.setRevision(m.getRevision() + 1); m.setPharmStatus(null); }
                update(m);
            }
            checkGroup(group(o.getGroupId()));
        }
        if (wasRejected) log(o, "MODIFY", before + " → " + summary(o));
        return toVOs(List.of(get(id)), false).getFirst();
    }

    /** 删除从未下达过的草稿；下达过的（退回后修改中）只能作废。 */
    @Transactional
    public void deleteDraft(Long id) {
        IpOrder o = get(id);
        writable(o.getAdmissionId());
        if (!IpOrder.DRAFT.equals(o.getStatus()) || o.getSubmittedAt() != null) throw new BizException("ipo.notDeletable");
        orders.deleteById(o.getId());
        herbs.delete(new LambdaQueryWrapper<IpOrderHerb>().eq(IpOrderHerb::getOrderId, o.getId()));
        // 组长被删：剩下的组员改挂新组长
        if (o.getGroupId() != null && o.getGroupId().equals(o.getId())) {
            List<IpOrder> rest = group(o.getId());
            if (rest.size() == 1) { rest.getFirst().setGroupId(null); update(rest.getFirst()); }
            else if (rest.size() > 1) rest.forEach(m -> { m.setGroupId(rest.getFirst().getId()); update(m); });
        }
    }

    /** 下达前预检合理用药（不改数据）。 */
    public CheckResult check(Long admissionId, List<Long> ids) {
        OrderContext ctx = writable(admissionId);
        List<IpOrder> batch = batch(ctx, ids);
        return new CheckResult(ruleCheck(ctx, batch));
    }

    /** 下达。有未处理的提示时返回 ok=false 和提示，医生填写理由 / 确认后再次下达。 */
    @Transactional
    public SubmitResult submit(Long admissionId, SubmitForm form) {
        OrderContext ctx = writable(admissionId);
        Staff me = me();
        staff.requireLicensed(me);
        List<IpOrder> batch = batch(ctx, form == null ? null : form.ids());
        List<DrugRules.Alert> alerts = ruleCheck(ctx, batch);
        Map<String, String> reasons = form.reasons() == null ? Map.of() : form.reasons();
        boolean confirmed = Boolean.TRUE.equals(form.confirmed());
        if (!DrugRules.unresolved(alerts, reasons, confirmed).isEmpty()) return new SubmitResult(false, alerts, List.of());

        LocalDateTime now = LocalDateTime.now();
        for (IpOrder o : batch) {
            // 重新取目录，防止开立后药品 / 项目被停用
            revalidate(o);
            List<AlertRecord> mine = alerts.stream().filter(a -> a.drugCode() == null || a.drugCode().equals(o.getItemCode())
                            || herbCodes(o).contains(a.drugCode()))
                    .map(a -> new AlertRecord(a.key(), a.type(), a.level().name(), a.drugCode(), a.drugName(), a.args(),
                            trim(reasons.get(a.key()), 200))).toList();
            o.setAlerts(mine.isEmpty() ? null : json.writeValueAsString(mine));
            o.setStatus(IpOrder.SUBMITTED);
            o.setSubmittedAt(now);
            o.setDoctorId(me.getId());
            o.setDoctorName(me.getName());
            o.setRejectSource(null);
            if (o.drug()) {
                o.setPharmStatus(IpOrder.PHARM_PENDING);
                o.setPharmPost(IpOrder.TEMP.equals(o.getOrderType()) && ST.equals(o.getFrequency()) ? 1 : 0);
                o.setPharmBy(null); o.setPharmName(null); o.setPharmAt(null); o.setPharmComment(null);
            }
            update(o);
            // 修改后重新下达：记 R{修改次数}，界面按语言显示
            log(o, "SUBMIT", o.getRevision() > 0 ? "R" + o.getRevision() : null);
        }
        return new SubmitResult(true, alerts, toVOs(batch.stream().map(o -> get(o.getId())).toList(), false));
    }

    /** 停止长期医嘱（停止时间可为将来），待护士校对后生效。 */
    @Transactional
    public List<OrderVO> stop(Long id, StopForm f) {
        IpOrder o = get(id);
        writable(o.getAdmissionId());
        Staff me = me();
        if (!IpOrder.LONG.equals(o.getOrderType())) throw new BizException("ipo.stopLongOnly");
        if (!IpOrder.VERIFIED.equals(o.getStatus())) throw new BizException("ipo.notStoppable");
        LocalDateTime now = LocalDateTime.now();
        // 不填停止时间：立即停止；医嘱尚未开始的，停在开始时间（等于不执行）
        LocalDateTime at = f == null || f.stopAt() == null ? (o.getStartAt().isAfter(now) ? o.getStartAt() : now) : f.stopAt();
        if (at.isBefore(now.minusMinutes(5))) throw new BizException("ipo.stopInPast");
        if (at.isBefore(o.getStartAt())) throw new BizException("ipo.stopBeforeStart");
        List<IpOrder> list = withGroup(o);
        for (IpOrder m : list) {
            if (!IpOrder.VERIFIED.equals(m.getStatus())) continue;
            m.setStatus(IpOrder.STOP_PENDING);
            m.setStopAt(at);
            m.setStopBy(me.getId());
            m.setStopName(me.getName());
            m.setStopRequestedAt(now);
            m.setStopReason(trim(f == null ? null : f.reason(), 200));
            update(m);
            log(m, "STOP", at.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        }
        return toVOs(list.stream().map(m -> get(m.getId())).toList(), false);
    }

    /** 作废：下达后、执行前。已校对的长期医嘱只能停止。 */
    @Transactional
    public List<OrderVO> cancel(Long id, String reason) {
        IpOrder o = get(id);
        writable(o.getAdmissionId());
        Staff me = me();
        String r = trim(reason, 200);
        if (r == null) throw new BizException("ipo.reasonRequired");
        boolean ok = Set.of(IpOrder.SUBMITTED, IpOrder.REJECTED, IpOrder.DRAFT).contains(o.getStatus())
                || (IpOrder.VERIFIED.equals(o.getStatus()) && IpOrder.TEMP.equals(o.getOrderType()));
        if (!ok) throw new BizException("ipo.notCancellable");
        if (IpOrder.DRAFT.equals(o.getStatus()) && o.getSubmittedAt() == null) throw new BizException("ipo.deleteDraftInstead");
        List<IpOrder> list = withGroup(o);
        for (IpOrder m : list) {
            if (Set.of(IpOrder.CANCELLED, IpOrder.STOPPED, IpOrder.COMPLETED).contains(m.getStatus())) continue;
            exec.beforeCancel(m, r);
        }
        LocalDateTime now = LocalDateTime.now();
        for (IpOrder m : list) {
            if (Set.of(IpOrder.CANCELLED, IpOrder.STOPPED, IpOrder.COMPLETED).contains(m.getStatus())) continue;
            exec.onCancelled(m);
            if (IpOrder.VERIFIED.equals(m.getStatus()) && IpOrder.TRANSFER.equals(m.getCategory())) admissions.clearTransferPlan(m.getAdmissionId(), m.getId());
            if (IpOrder.VERIFIED.equals(m.getStatus()) && IpOrder.DISCHARGE.equals(m.getCategory())) admissions.clearDischargePlan(m.getAdmissionId(), m.getId());
            m.setStatus(IpOrder.CANCELLED);
            m.setCancelBy(me.getId());
            m.setCancelName(me.getName());
            m.setCancelledAt(now);
            m.setCancelReason(r);
            update(m);
            log(m, "CANCEL", r);
        }
        return toVOs(list.stream().map(m -> get(m.getId())).toList(), false);
    }

    // ------------------------------------------------------------------ 药师审核

    /** 某药房待审核的药品医嘱（含立即医嘱的事后审核），按患者分组。pharmacyId 的访问权限由调用方（药房模块）校验。 */
    public List<PatientOrders> pharmQueue(Long pharmacyId) {
        List<IpOrder> list = orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getExecDeptId, pharmacyId)
                .eq(IpOrder::getPharmStatus, IpOrder.PHARM_PENDING)
                .in(IpOrder::getStatus, IpOrder.SUBMITTED, IpOrder.VERIFIED, IpOrder.STOP_PENDING, IpOrder.COMPLETED));
        return byPatient(list, List.of(), false);
    }

    @Transactional
    public List<OrderVO> pharmReview(Long pharmacyId, ReviewForm f) {
        Staff me = me();
        staff.requireLicensed(me);
        boolean ok = f != null && Boolean.TRUE.equals(f.ok());
        String comment = trim(f == null ? null : f.comment(), 200);
        if (!ok && comment == null) throw new BizException("ipo.reasonRequired");
        List<IpOrder> list = expand(f == null ? null : f.ids());
        LocalDateTime now = LocalDateTime.now();
        for (IpOrder o : list) {
            if (!pharmacyId.equals(o.getExecDeptId())) throw new BizException(HttpStatus.FORBIDDEN, "pharmacy.noAccess");
            if (!IpOrder.PHARM_PENDING.equals(o.getPharmStatus()) || IpOrder.CANCELLED.equals(o.getStatus()))
                throw new BizException("ipo.notPendingReview", o.getItemName());
        }
        for (IpOrder o : list) {
            o.setPharmStatus(ok ? IpOrder.PHARM_APPROVED : IpOrder.PHARM_REJECTED);
            o.setPharmBy(me.getId());
            o.setPharmName(me.getName());
            o.setPharmAt(now);
            o.setPharmComment(comment);
            // 未校对的退回医生；立即医嘱已先执行的保留原状态，只记录审核意见（医生看到"事后审核不通过"自行停止或作废）
            if (!ok && IpOrder.SUBMITTED.equals(o.getStatus())) reject(o, me, IpOrder.SRC_PHARM, comment, now);
            update(o);
            log(o, ok ? "PHARM_APPROVE" : "PHARM_REJECT", comment);
        }
        return toVOs(list.stream().map(o -> get(o.getId())).toList(), false);
    }

    // ------------------------------------------------------------------ 护士校对

    /** 病区待校对：新下达的医嘱（药品须药师审核通过，立即医嘱除外）与停止待校对的医嘱，按患者分组。 */
    public List<PatientOrders> verifyQueue(Long wardId) {
        admissions.checkWardAccess(wardId);
        List<IpOrder> list = orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getWardId, wardId)
                .in(IpOrder::getStatus, IpOrder.SUBMITTED, IpOrder.STOP_PENDING));
        List<IpOrder> news = list.stream().filter(o -> IpOrder.SUBMITTED.equals(o.getStatus())).toList();
        List<IpOrder> stops = list.stream().filter(o -> IpOrder.STOP_PENDING.equals(o.getStatus())).toList();
        return byPatient(news, stops, true);
    }

    @Transactional
    public List<OrderVO> verify(List<Long> ids) {
        Staff me = me();
        staff.requireLicensed(me);
        List<IpOrder> list = expand(ids);
        for (IpOrder o : list) {
            admissions.orderContext(o.getAdmissionId());
            if (!IpOrder.SUBMITTED.equals(o.getStatus())) throw new BizException("ipo.notPendingVerify", o.getItemName());
            if (!verifiable(o)) throw new BizException("ipo.waitPharm", o.getItemName());
        }
        LocalDateTime now = LocalDateTime.now();
        Set<Long> careChanged = new HashSet<>();
        for (IpOrder o : list) {
            o.setStatus(IpOrder.VERIFIED);
            o.setVerifiedBy(me.getId());
            o.setVerifiedName(me.getName());
            o.setVerifiedAt(now);
            update(o);
            log(o, "VERIFY", null);
            // 新的护理等级 / 饮食 / 病情医嘱生效时，自动停止该患者原来的同类长期医嘱
            if (IpOrder.CARE_FLAGS.contains(o.getCategory())) {
                autoStopOthers(o, me, now);
                careChanged.add(o.getAdmissionId());
            }
            // 护理等级生效后立即补计护理费（入科当天按当天第一个护理等级）
            if (IpOrder.NURSING.equals(o.getCategory())) daily.billAfterCommit(o.getAdmissionId());
            // 转科 / 出院医嘱生效：病区可办理转出 / 出院核对
            if (IpOrder.TRANSFER.equals(o.getCategory()))
                admissions.setTransferPlan(o.getAdmissionId(), o.getId(), o.getTargetDeptId(), o.getTargetWardId());
            if (IpOrder.DISCHARGE.equals(o.getCategory()))
                admissions.setDischargePlan(o.getAdmissionId(), o.getId(), o.getStartAt(), o.getDischargeWay());
        }
        careChanged.forEach(this::refreshCareFlags);
        // 拆分执行记录；检查检验发往 LIS / PACS
        exec.onVerified(list.stream().map(o -> get(o.getId())).toList());
        return toVOs(list.stream().map(o -> get(o.getId())).toList(), false);
    }

    @Transactional
    public List<OrderVO> reject(IdsForm f) {
        Staff me = me();
        String r = trim(f == null ? null : f.reason(), 200);
        if (r == null) throw new BizException("ipo.reasonRequired");
        List<IpOrder> list = expand(f.ids());
        for (IpOrder o : list) {
            admissions.orderContext(o.getAdmissionId());
            if (!IpOrder.SUBMITTED.equals(o.getStatus())) throw new BizException("ipo.notPendingVerify", o.getItemName());
        }
        LocalDateTime now = LocalDateTime.now();
        for (IpOrder o : list) {
            reject(o, me, IpOrder.SRC_NURSE, r, now);
            update(o);
            log(o, "REJECT", r);
        }
        return toVOs(list.stream().map(o -> get(o.getId())).toList(), false);
    }

    @Transactional
    public List<OrderVO> verifyStop(List<Long> ids) {
        Staff me = me();
        staff.requireLicensed(me);
        List<IpOrder> list = expand(ids);
        for (IpOrder o : list) {
            admissions.orderContext(o.getAdmissionId());
            if (!IpOrder.STOP_PENDING.equals(o.getStatus())) throw new BizException("ipo.notPendingStop", o.getItemName());
        }
        LocalDateTime now = LocalDateTime.now();
        Set<Long> careChanged = new HashSet<>();
        for (IpOrder o : list) {
            o.setStatus(IpOrder.STOPPED);
            o.setStopVerifiedBy(me.getId());
            o.setStopVerifiedName(me.getName());
            o.setStopVerifiedAt(now);
            update(o);
            log(o, "STOP_VERIFY", null);
            exec.onStopped(get(o.getId()));
            if (IpOrder.CARE_FLAGS.contains(o.getCategory())) careChanged.add(o.getAdmissionId());
        }
        careChanged.forEach(this::refreshCareFlags);
        return toVOs(list.stream().map(o -> get(o.getId())).toList(), false);
    }

    // ------------------------------------------------------------------ 内部：表单 → 医嘱

    /** 把表单内容写到医嘱上（校验目录、计算总量、执行科室）。中药返回明细。 */
    private List<IpOrderHerb> apply(IpOrder o, OrderForm f, OrderContext ctx) {
        String type = f.orderType(), cat = f.category();
        if (!IpOrder.LONG.equals(type) && !IpOrder.TEMP.equals(type)) throw new BizException("error.validation", "orderType");
        if (cat == null || !IpOrder.CATEGORIES.contains(cat)) throw new BizException("error.validation", "category");
        if ((IpOrder.HERBAL.equals(cat) || IpOrder.EXAM.equals(cat) || IpOrder.ADT.contains(cat)) && !IpOrder.TEMP.equals(type))
            throw new BizException("ipo.tempOnly");
        if (IpOrder.CARE_FLAGS.contains(cat) && !IpOrder.LONG.equals(type)) throw new BizException("ipo.longOnly");
        o.setOrderType(type);
        o.setCategory(cat);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime start = f.startAt() == null ? now : f.startAt();
        if (start.isBefore(now.minusHours(24)) || start.isAfter(now.plusDays(7))) throw new BizException("ipo.startOutOfRange");
        o.setStartAt(start);
        o.setRemark(trim(f.remark(), 200));
        // 先清空各类别专用字段，再按类别填
        o.setItemCode(null); o.setSpec(null); o.setDose(null); o.setDoseUnit(null); o.setRoute(null); o.setFrequency(null);
        o.setQty(null); o.setUnit(null); o.setDays(null); o.setHerbForm(null); o.setHerbDoses(null); o.setDecoction(null);
        o.setHerbFrequency(null); o.setHerbUsage(null); o.setSkinTest(0); o.setClinicalNote(null); o.setExecDeptId(null);
        o.setTargetDeptId(null); o.setTargetWardId(null); o.setDischargeWay(null);
        List<IpOrderHerb> out = List.of();
        switch (cat) {
            case IpOrder.DRUG -> applyDrug(o, f);
            case IpOrder.HERBAL -> out = applyHerbal(o, f);
            case IpOrder.TREAT, IpOrder.NURSING, IpOrder.EXAM -> applyItem(o, f, ctx);
            case IpOrder.DIET, IpOrder.CONDITION -> {
                String code = trim(f.itemCode(), 32);
                DictItem d = code == null ? null : dict.items(IpOrder.DIET.equals(cat) ? "DIET" : "ILL_STATE", true).stream().filter(x -> x.getItemCode().equals(code)).findFirst().orElse(null);
                if (d == null) throw new BizException("catalog.codeNotFound", String.valueOf(code));
                o.setItemCode(code);
                o.setItemName(d.getName());
                o.setExecDeptId(ctx.wardId());
            }
            case IpOrder.TRANSFER, IpOrder.DISCHARGE -> applyAdt(o, f, ctx);
            default -> { // TEXT 嘱托
                String c = trim(f.content(), 500);
                if (c == null) throw new BizException("ipo.contentRequired");
                o.setItemName(c);
                o.setFrequency(freq(f.frequency(), false) == null ? null : f.frequency());
                o.setExecDeptId(ctx.wardId());
            }
        }
        return out;
    }

    /** 转科 / 出院医嘱：在院患者才能开；同一患者同时只能有一条未完成的转科或出院医嘱。 */
    private void applyAdt(IpOrder o, OrderForm f, OrderContext ctx) {
        if (!ctx.inWard()) throw new BizException("ipo.adtNotInWard");
        if (orders.exists(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getAdmissionId, ctx.id()).in(IpOrder::getCategory, IpOrder.ADT)
                .in(IpOrder::getStatus, IpOrder.DRAFT, IpOrder.SUBMITTED, IpOrder.VERIFIED).ne(o.getId() != null, IpOrder::getId, o.getId())))
            throw new BizException("ipo.adtExists");
        o.setExecDeptId(ctx.wardId());
        if (IpOrder.TRANSFER.equals(o.getCategory())) {
            Dept d = f.targetDeptId() == null ? null : activeDept(f.targetDeptId());
            Dept w = f.targetWardId() == null ? null : activeDept(f.targetWardId());
            if (d == null || !"DEPT".equals(d.getUnitType()) || !Integer.valueOf(1).equals(d.getInpatient())) throw new BizException("ipo.transferDeptInvalid");
            if (w == null || !"WARD".equals(w.getUnitType())) throw new BizException("ipo.transferWardInvalid");
            if (d.getId().equals(ctx.deptId()) && w.getId().equals(ctx.wardId())) throw new BizException("ipo.transferSame");
            o.setTargetDeptId(d.getId());
            o.setTargetWardId(w.getId());
            o.setItemName("转科：" + d.getName() + " / " + w.getName());
        } else {
            String way = trim(f.dischargeWay(), 4);
            DictItem d = way == null ? null : dict.items("DISCHARGE_WAY", true).stream().filter(x -> x.getItemCode().equals(way)).findFirst().orElse(null);
            if (d == null) throw new BizException("ipo.dischargeWayRequired");
            o.setDischargeWay(way);
            o.setItemName("出院（" + d.getName() + "）");
        }
    }

    private Dept activeDept(Long id) {
        try {
            Dept d = depts.get(id);
            return Integer.valueOf(1).equals(d.getStatus()) ? d : null;
        } catch (BizException e) { return null; }
    }

    private void applyDrug(IpOrder o, OrderForm f) {
        Drug d = drugs.findByCode(trim(f.itemCode(), 32));
        if (d == null || !Integer.valueOf(1).equals(d.getStatus())) throw new BizException("catalog.codeNotFound", String.valueOf(f.itemCode()));
        if (!WESTERN.contains(d.getDrugCategory())) throw new BizException("clinic.wrongDrugCategory", d.getName());
        if (f.dose() == null || f.dose().signum() <= 0) throw new BizException("clinic.doseRequired", d.getName());
        Frequency fr = freq(f.frequency(), true);
        boolean temp = IpOrder.TEMP.equals(o.getOrderType());
        if (!temp && ST.equals(fr.getCode())) throw new BizException("ipo.longNoSt");
        o.setItemCode(d.getCode());
        o.setItemName(d.getName());
        o.setSpec(d.getSpec());
        o.setDose(f.dose());
        o.setDoseUnit(d.getDoseUnit());
        o.setRoute(trim(f.route(), 20) == null ? d.getDefaultRoute() : f.route().trim());
        o.setFrequency(fr.getCode());
        o.setUnit(d.getUnit());
        o.setSkinTest(Integer.valueOf(1).equals(d.getSkinTest()) ? 1 : 0);
        if (temp) {
            if (f.days() != null && (f.days() < 1 || f.days() > 30)) throw new BizException("error.validation", "days");
            o.setDays(f.days());
            BigDecimal q = f.qty() != null && f.qty().signum() > 0 ? f.qty() : ClinicService.defaultQty(d, f.dose(), fr, f.days());
            o.setQty(q.setScale(d.getQtyDecimals() == null ? 0 : d.getQtyDecimals(), RoundingMode.CEILING));
        }
        o.setExecDeptId(pharmacy("pha.inpatientPharmacy", "P0401"));
    }

    private List<IpOrderHerb> applyHerbal(IpOrder o, OrderForm f) {
        if (!HERB_FORMS.contains(f.herbForm())) throw new BizException("error.validation", "herbForm");
        if (f.herbDoses() == null || f.herbDoses() < 1 || f.herbDoses() > 99) throw new BizException("error.validation", "herbDoses");
        List<HerbForm> lines = f.herbs() == null ? List.of() : f.herbs().stream().filter(h -> h.drugCode() != null).toList();
        if (lines.isEmpty()) throw new BizException("clinic.rxEmpty");
        if (lines.size() > 40) throw new BizException("clinic.tooManyItems", 40);
        Map<String, Drug> dm = drugs.mapByCodes(lines.stream().map(HerbForm::drugCode).toList());
        List<IpOrderHerb> out = new ArrayList<>();
        int sort = 0;
        for (HerbForm h : lines) {
            Drug d = dm.get(h.drugCode());
            if (d == null || !Integer.valueOf(1).equals(d.getStatus())) throw new BizException("catalog.codeNotFound", h.drugCode());
            if (!f.herbForm().equals(d.getDrugCategory())) throw new BizException("clinic.wrongDrugCategory", d.getName());
            if (h.dose() == null || h.dose().signum() <= 0) throw new BizException("clinic.doseRequired", d.getName());
            IpOrderHerb x = new IpOrderHerb();
            x.setSortNo(sort++);
            x.setDrugCode(d.getCode());
            x.setDrugName(d.getName());
            x.setSpec(d.getSpec());
            x.setDose(h.dose());
            x.setUnit(d.getUnit());
            x.setQty(h.dose().multiply(BigDecimal.valueOf(f.herbDoses())));
            x.setDecoctMethod(trim(h.decoctMethod(), 20));
            x.setRemark(trim(h.remark(), 200));
            out.add(x);
        }
        String names = out.stream().map(IpOrderHerb::getDrugName).collect(Collectors.joining("、"));
        o.setItemName(names.length() > 480 ? names.substring(0, 480) + "…" : names);
        o.setHerbForm(f.herbForm());
        o.setHerbDoses(f.herbDoses());
        o.setDecoction("AGENT".equals(f.decoction()) ? "AGENT" : "SELF");
        o.setHerbFrequency(freq(f.herbFrequency(), false) == null ? null : f.herbFrequency());
        o.setHerbUsage(trim(f.herbUsage(), 200));
        o.setQty(BigDecimal.valueOf(f.herbDoses()));
        o.setUnit("剂");
        o.setExecDeptId(pharmacy("pha.herbalPharmacy", "P0402"));
        return out;
    }

    private void applyItem(IpOrder o, OrderForm f, OrderContext ctx) {
        ClinicalItem it = items.findByCode(trim(f.itemCode(), 32));
        if (it == null || !Integer.valueOf(1).equals(it.getStatus()) || !Integer.valueOf(1).equals(it.getForInpatient()))
            throw new BizException("catalog.codeNotFound", String.valueOf(f.itemCode()));
        Set<String> allowed = switch (o.getCategory()) {
            case IpOrder.NURSING -> Set.of("NURSING");
            case IpOrder.EXAM -> EXAM_TYPES;
            default -> TREAT_TYPES;
        };
        if (!allowed.contains(it.getRequestType()) || dailyItems().contains(it.getCode())) throw new BizException("ipo.wrongItem", it.getName());
        o.setItemCode(it.getCode());
        o.setItemName(it.getName());
        o.setUnit(it.getUnit());
        boolean temp = IpOrder.TEMP.equals(o.getOrderType());
        if (IpOrder.TREAT.equals(o.getCategory())) {
            Frequency fr = freq(f.frequency(), !temp);
            o.setFrequency(fr == null ? null : fr.getCode());
        }
        if (temp) {
            BigDecimal q = f.qty() == null || f.qty().signum() <= 0 ? BigDecimal.ONE : f.qty();
            o.setQty(q.setScale(it.getQtyDecimals() == null ? 0 : it.getQtyDecimals(), RoundingMode.CEILING));
        }
        if (IpOrder.EXAM.equals(o.getCategory())) o.setClinicalNote(trim(f.clinicalNote(), 500));
        // 执行科室：项目固定的执行科室（医技、手术室等），否则本病区
        Long exec = "FIXED".equals(it.getExecMode()) && it.getExecDeptId() != null ? it.getExecDeptId() : null;
        if (exec == null && f.execDeptId() != null && IpOrder.EXAM.equals(o.getCategory())) exec = depts.get(f.execDeptId()).getId();
        o.setExecDeptId(exec == null ? ctx.wardId() : exec);
    }

    /** 下达时复核：药品 / 项目仍在用。 */
    private void revalidate(IpOrder o) {
        if (IpOrder.DRUG.equals(o.getCategory())) {
            Drug d = drugs.findByCode(o.getItemCode());
            if (d == null || !Integer.valueOf(1).equals(d.getStatus())) throw new BizException("catalog.codeNotFound", o.getItemName());
        } else if (Set.of(IpOrder.TREAT, IpOrder.NURSING, IpOrder.EXAM).contains(o.getCategory())) {
            ClinicalItem it = items.findByCode(o.getItemCode());
            if (it == null || !Integer.valueOf(1).equals(it.getStatus())) throw new BizException("catalog.codeNotFound", o.getItemName());
        } else if (IpOrder.HERBAL.equals(o.getCategory())) {
            Map<String, Drug> dm = drugs.mapByCodes(herbCodes(o));
            for (String c : herbCodes(o)) {
                Drug d = dm.get(c);
                if (d == null || !Integer.valueOf(1).equals(d.getStatus())) throw new BizException("catalog.codeNotFound", c);
            }
        }
    }

    private Frequency freq(String code, boolean required) {
        String c = trim(code, 20);
        if (c == null) {
            if (required) throw new BizException("ipo.frequencyRequired");
            return null;
        }
        Frequency fr = frequencies.findByCode(c);
        if (fr == null) throw new BizException("catalog.codeNotFound", c);
        return fr;
    }

    private Long pharmacy(String key, String def) {
        String code = params.get(key, def);
        Dept d = code == null || code.isBlank() ? null : depts.findByCode(code.trim());
        if (d == null) throw new BizException("pharmacy.notConfigured");
        return d.getId();
    }

    private Set<String> dailyItems() {
        return Arrays.stream(params.get("ipd.dailyItems", "90000007").split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    }

    // ------------------------------------------------------------------ 内部：合理用药

    private List<DrugRules.Alert> ruleCheck(OrderContext ctx, List<IpOrder> batch) {
        Patient p = patients.get(ctx.patientId());
        List<DrugRules.Allergen> allergens = patients.allergiesOf(p.getId()).stream()
                .map(a -> new DrugRules.Allergen(a.getAllergenCode(), a.getAllergenName())).toList();
        List<DrugRules.Interaction> rules = interactions.selectList(new LambdaQueryWrapper<InteractionRule>().eq(InteractionRule::getStatus, 1))
                .stream().map(r -> new DrugRules.Interaction(r.getFirstKind(), r.getFirstValue(), r.getSecondKind(), r.getSecondValue(),
                        r.getSeverity(), r.getDescription(), r.getDescriptionEn())).toList();
        Double age = ClinicService.ageYears(p.getBirthDate());
        int pedAge = params.getInt("rx.pediatricAge", 14);
        String abx = clinic.abxLevel(me());
        Set<Long> ids = batch.stream().map(IpOrder::getId).collect(Collectors.toSet());

        List<DrugRules.Alert> out = new ArrayList<>();
        // 西药 / 中成药：本批一起检查，其他有效药品医嘱作为"正在使用"
        List<IpOrder> western = batch.stream().filter(o -> IpOrder.DRUG.equals(o.getCategory())).toList();
        if (!western.isEmpty() || batch.stream().anyMatch(IpOrder::drug)) {
            Map<String, Drug> dm = drugs.mapByCodes(western.stream().map(IpOrder::getItemCode).toList());
            Map<String, Frequency> fm = frequencies.mapByCodes(western.stream().map(IpOrder::getFrequency).filter(Objects::nonNull).toList());
            List<DrugRules.Line> lines = western.stream().filter(o -> dm.containsKey(o.getItemCode())).map(o -> {
                Frequency fr = fm.get(o.getFrequency());
                return new DrugRules.Line(ClinicService.info(dm.get(o.getItemCode())), o.getDose(), fr == null ? null : fr.getTimes(),
                        fr == null ? null : fr.getPeriodDays(), o.getDays());
            }).toList();
            DrugRules.Context c = new DrugRules.Context(age, null, pedAge, p.getAllergyStatus(), allergens, "WESTERN", "NORMAL", null,
                    366, 366, abx, otherActive(ctx.id(), ids), rules);
            if (!lines.isEmpty()) out.addAll(DrugRules.check(c, lines));
        }
        // 中药：每张方子单独检查
        for (IpOrder o : batch) {
            if (!IpOrder.HERBAL.equals(o.getCategory())) continue;
            List<IpOrderHerb> hs = herbsOf(o.getId());
            Map<String, Drug> dm = drugs.mapByCodes(hs.stream().map(IpOrderHerb::getDrugCode).toList());
            List<DrugRules.Line> lines = hs.stream().filter(h -> dm.containsKey(h.getDrugCode()))
                    .map(h -> new DrugRules.Line(ClinicService.info(dm.get(h.getDrugCode())), h.getDose(), null, null, null)).toList();
            DrugRules.Context c = new DrugRules.Context(age, null, pedAge, p.getAllergyStatus(), allergens, "HERBAL", "NORMAL",
                    o.getHerbDoses(), 366, 366, abx, List.of(), rules);
            for (DrugRules.Alert a : DrugRules.check(c, lines)) if (out.stream().noneMatch(x -> x.key().equals(a.key()))) out.add(a);
        }
        return out;
    }

    /** 该患者正在使用的其他药品：有效的长期药品医嘱、24 小时内的临时药品医嘱。 */
    private List<DrugRules.DrugInfo> otherActive(Long admissionId, Set<Long> exclude) {
        LocalDateTime now = LocalDateTime.now();
        List<IpOrder> list = orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getAdmissionId, admissionId)
                .eq(IpOrder::getCategory, IpOrder.DRUG).in(IpOrder::getStatus, IpOrder.SUBMITTED, IpOrder.VERIFIED, IpOrder.STOP_PENDING,
                        IpOrder.COMPLETED));
        List<String> codes = list.stream().filter(o -> !exclude.contains(o.getId()))
                .filter(o -> IpOrder.LONG.equals(o.getOrderType()) ? (o.getStopAt() == null || o.getStopAt().isAfter(now))
                        : o.getSubmittedAt() != null && o.getSubmittedAt().isAfter(now.minusHours(24)))
                .map(IpOrder::getItemCode).distinct().toList();
        Map<String, Drug> dm = drugs.mapByCodes(codes);
        return codes.stream().map(dm::get).filter(Objects::nonNull).map(ClinicService::info).toList();
    }

    // ------------------------------------------------------------------ 内部：工具

    private OrderContext writable(Long admissionId) {
        OrderContext ctx = admissions.orderContext(admissionId);
        if (!ctx.inWard()) throw new BizException("ipo.notInWard");
        return ctx;
    }

    /** 本次下达的医嘱：必须是本住院记录的草稿；成组的自动带上整组。 */
    private List<IpOrder> batch(OrderContext ctx, List<Long> ids) {
        if (ids == null || ids.isEmpty()) throw new BizException("ipo.empty");
        List<IpOrder> list = expand(ids);
        for (IpOrder o : list) {
            if (!o.getAdmissionId().equals(ctx.id())) throw new BizException("error.validation", "ids");
            if (!IpOrder.DRAFT.equals(o.getStatus())) throw new BizException("ipo.notDraft", o.getItemName());
        }
        return list;
    }

    /** 按 id 取医嘱并展开成组医嘱（去重、保持顺序）。 */
    private List<IpOrder> expand(List<Long> ids) {
        if (ids == null || ids.isEmpty()) throw new BizException("ipo.empty");
        Map<Long, IpOrder> out = new LinkedHashMap<>();
        for (IpOrder o : orders.selectByIds(new LinkedHashSet<>(ids))) {
            if (o.getGroupId() == null) out.putIfAbsent(o.getId(), o);
            else group(o.getGroupId()).forEach(m -> out.putIfAbsent(m.getId(), m));
        }
        if (out.isEmpty()) throw BizException.notFound("order");
        return sorted(new ArrayList<>(out.values()));
    }

    private List<IpOrder> withGroup(IpOrder o) { return o.getGroupId() == null ? List.of(o) : group(o.getGroupId()); }

    private List<IpOrder> group(Long groupId) {
        return orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getGroupId, groupId).orderByAsc(IpOrder::getSortNo));
    }

    private void checkGroup(List<IpOrder> g) {
        if (g.size() < 2) return;
        IpOrder a = g.getFirst();
        for (IpOrder b : g) {
            if (!IpOrder.DRUG.equals(b.getCategory())) throw new BizException("ipo.groupDrugOnly");
            if (!Objects.equals(a.getOrderType(), b.getOrderType()) || !Objects.equals(a.getFrequency(), b.getFrequency())
                    || !Objects.equals(a.getRoute(), b.getRoute()) || !Objects.equals(a.getStartAt(), b.getStartAt()))
                throw new BizException("ipo.groupMismatch");
        }
    }

    private boolean verifiable(IpOrder o) {
        return IpOrder.SUBMITTED.equals(o.getStatus())
                && (!o.drug() || IpOrder.PHARM_APPROVED.equals(o.getPharmStatus()) || Integer.valueOf(1).equals(o.getPharmPost()));
    }

    private void reject(IpOrder o, Staff me, String source, String reason, LocalDateTime now) {
        o.setStatus(IpOrder.REJECTED);
        o.setRejectSource(source);
        o.setRejectReason(reason);
        o.setRejectedBy(me.getId());
        o.setRejectedName(me.getName());
        o.setRejectedAt(now);
    }

    /** 新护理等级 / 饮食医嘱校对后，停止该患者其他同类有效长期医嘱（不需要再校对）。 */
    private void autoStopOthers(IpOrder o, Staff me, LocalDateTime now) {
        List<IpOrder> others = orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getAdmissionId, o.getAdmissionId())
                .eq(IpOrder::getCategory, o.getCategory()).in(IpOrder::getStatus, IpOrder.VERIFIED, IpOrder.STOP_PENDING)
                .ne(IpOrder::getId, o.getId()));
        for (IpOrder x : others) {
            x.setStatus(IpOrder.STOPPED);
            if (x.getStopAt() == null || x.getStopAt().isAfter(now)) x.setStopAt(now);
            if (x.getStopBy() == null) { x.setStopBy(me.getId()); x.setStopName(me.getName()); x.setStopRequestedAt(now); }
            x.setStopReason("AUTO:" + o.getOrderNo());   // 界面显示为"新医嘱 … 生效，自动停止"
            x.setStopVerifiedBy(me.getId());
            x.setStopVerifiedName(me.getName());
            x.setStopVerifiedAt(now);
            update(x);
            log(x, "AUTO_STOP", o.getOrderNo() + " " + o.getItemName());
            exec.onStopped(get(x.getId()));
        }
    }

    // ------------------------------------------------------------------ 出入转（由 ClinicalAdmissionHook 调用，在病区事务内）

    /** 转出 / 出院时未处理的医嘱：未校对（新开、停止待校对）、医生草稿。 */
    List<IpOrder> unhandled(Long admissionId, Collection<String> statuses) {
        return orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getAdmissionId, admissionId).in(IpOrder::getStatus, statuses)
                .orderByAsc(IpOrder::getStartAt));
    }

    /** 停止全部有效长期医嘱（stopAt = at），出入转医嘱置为已完成。不更新床位卡（由住院模块清空护理等级 / 饮食）。 */
    void stopAllFor(Long admissionId, Long adtOrderId, LocalDateTime at, String reason) {
        Staff me = me();
        IpOrder adt = adtOrderId == null ? null : orders.selectById(adtOrderId);
        for (IpOrder x : orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getAdmissionId, admissionId)
                .eq(IpOrder::getOrderType, IpOrder.LONG).in(IpOrder::getStatus, IpOrder.VERIFIED, IpOrder.STOP_PENDING))) {
            x.setStatus(IpOrder.STOPPED);
            if (x.getStopAt() == null || x.getStopAt().isAfter(at)) x.setStopAt(at);
            if (x.getStopBy() == null) { x.setStopBy(me.getId()); x.setStopName(me.getName()); x.setStopRequestedAt(at); }
            x.setStopReason("AUTO:" + (adt == null ? reason : adt.getOrderNo()));
            x.setStopVerifiedBy(me.getId());
            x.setStopVerifiedName(me.getName());
            x.setStopVerifiedAt(at);
            update(x);
            log(x, "AUTO_STOP", adt == null ? reason : adt.getOrderNo() + " " + adt.getItemName());
            exec.onStopped(get(x.getId()));
        }
        if (adt != null && IpOrder.VERIFIED.equals(adt.getStatus())) {
            adt.setStatus(IpOrder.COMPLETED);
            update(adt);
            log(adt, "EXECUTE", null);
        }
    }

    /** 按当前有效的护理等级 / 饮食 / 病情医嘱更新床位卡。 */
    private void refreshCareFlags(Long admissionId) {
        LocalDateTime now = LocalDateTime.now();
        List<IpOrder> live = orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getAdmissionId, admissionId)
                .in(IpOrder::getCategory, IpOrder.CARE_FLAGS).in(IpOrder::getStatus, IpOrder.VERIFIED, IpOrder.STOP_PENDING)
                .orderByDesc(IpOrder::getVerifiedAt));
        Function<String, String> latest = cat -> live.stream().filter(o -> cat.equals(o.getCategory()))
                .filter(o -> o.getStopAt() == null || o.getStopAt().isAfter(now)).map(IpOrder::getItemCode).findFirst().orElse(null);
        admissions.setCareFlags(admissionId, latest.apply(IpOrder.NURSING), latest.apply(IpOrder.DIET), latest.apply(IpOrder.CONDITION));
    }

    private List<PatientOrders> byPatient(List<IpOrder> news, List<IpOrder> stops, boolean forNurse) {
        Set<Long> admIds = new LinkedHashSet<>();
        news.forEach(o -> admIds.add(o.getAdmissionId()));
        stops.forEach(o -> admIds.add(o.getAdmissionId()));
        if (admIds.isEmpty()) return List.of();
        Map<Long, AdmissionService.AdmissionVO> adm = admissions.views(admIds).stream()
                .collect(Collectors.toMap(AdmissionService.AdmissionVO::id, Function.identity()));
        Map<Long, List<OrderVO>> n = toVOs(sorted(news), forNurse).stream().collect(Collectors.groupingBy(OrderVO::admissionId, LinkedHashMap::new, Collectors.toList()));
        Map<Long, List<OrderVO>> s = toVOs(sorted(stops), forNurse).stream().collect(Collectors.groupingBy(OrderVO::admissionId, LinkedHashMap::new, Collectors.toList()));
        List<PatientOrders> out = new ArrayList<>();
        for (Long id : admIds) {
            AdmissionService.AdmissionVO a = adm.get(id);
            if (a == null) continue;
            List<OrderVO> nl = n.getOrDefault(id, List.of());
            int waiting = forNurse ? (int) nl.stream().filter(o -> !o.verifiable()).count() : 0;
            out.add(new PatientOrders(a, nl, s.getOrDefault(id, List.of()), waiting));
        }
        out.sort(Comparator.comparing((PatientOrders p) -> p.admission().bedNo() == null ? "~" : String.format("%6s", p.admission().bedNo())));
        return out;
    }

    private List<IpOrder> sorted(List<IpOrder> in) {
        List<IpOrder> list = new ArrayList<>(in);
        list.sort(Comparator.comparing(IpOrder::getOrderType).thenComparing(IpOrder::getStartAt)
                .thenComparing(o -> o.getGroupId() == null ? o.getId() : o.getGroupId()).thenComparing(IpOrder::getSortNo));
        return list;
    }

    private int nextSort(Long admissionId) {
        return orders.selectList(new LambdaQueryWrapper<IpOrder>().eq(IpOrder::getAdmissionId, admissionId).select(IpOrder::getSortNo))
                .stream().map(IpOrder::getSortNo).filter(Objects::nonNull).max(Integer::compare).orElse(0) + 1;
    }

    private IpOrder get(Long id) {
        IpOrder o = orders.selectById(id);
        if (o == null) throw BizException.notFound("order");
        return o;
    }

    private void update(IpOrder o) {
        if (orders.updateById(o) != 1) throw new BizException("error.concurrentUpdate");
    }

    private void saveHerbs(IpOrder o, List<IpOrderHerb> hs) {
        for (IpOrderHerb h : hs) {
            h.setId(IdWorker.getId());
            h.setOrderId(o.getId());
            herbs.insert(h);
        }
    }

    private List<IpOrderHerb> herbsOf(Long orderId) {
        return herbs.selectList(new LambdaQueryWrapper<IpOrderHerb>().eq(IpOrderHerb::getOrderId, orderId).orderByAsc(IpOrderHerb::getSortNo));
    }

    private List<String> herbCodes(IpOrder o) {
        return IpOrder.HERBAL.equals(o.getCategory()) ? herbsOf(o.getId()).stream().map(IpOrderHerb::getDrugCode).toList() : List.of();
    }

    private void log(IpOrder o, String action, String comment) {
        IpOrderLog l = new IpOrderLog();
        l.setOrderId(o.getId());
        l.setAction(action);
        Long sid = CurrentUser.get().staffId();
        l.setOperatorId(sid);
        l.setOperatorName(sid == null ? CurrentUser.get().displayName() : staff.get(sid).getName());
        l.setComment(trim(comment, 500));
        logs.insert(l);
    }

    private static String summary(IpOrder o) {
        StringBuilder b = new StringBuilder(o.getItemName());
        if (o.getDose() != null) b.append(' ').append(o.getDose().stripTrailingZeros().toPlainString()).append(Objects.toString(o.getDoseUnit(), ""));
        if (o.getRoute() != null) b.append(' ').append(o.getRoute());
        if (o.getFrequency() != null) b.append(' ').append(o.getFrequency());
        if (o.getQty() != null) b.append(" ×").append(o.getQty().stripTrailingZeros().toPlainString());
        return b.toString();
    }

    private Staff me() {
        Long sid = CurrentUser.get().staffId();
        if (sid == null) throw new BizException(HttpStatus.FORBIDDEN, "opd.notDoctor");
        return staff.get(sid);
    }

    private static String trim(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    // ------------------------------------------------------------------ 展示

    private List<OrderVO> toVOs(List<IpOrder> list, boolean forNurse) {
        if (list.isEmpty()) return List.of();
        Map<String, Drug> dm = drugs.mapByCodes(list.stream().filter(o -> IpOrder.DRUG.equals(o.getCategory())).map(IpOrder::getItemCode).toList());
        Map<String, ClinicalItem> im = items.mapByCodes(list.stream()
                .filter(o -> Set.of(IpOrder.TREAT, IpOrder.NURSING, IpOrder.EXAM).contains(o.getCategory())).map(IpOrder::getItemCode).toList());
        Map<String, DictItem> diets = list.stream().anyMatch(o -> IpOrder.DIET.equals(o.getCategory()))
                ? dict.items("DIET", false).stream().collect(Collectors.toMap(DictItem::getItemCode, Function.identity(), (a, b) -> a)) : Map.of();
        Map<String, DictItem> ills = list.stream().anyMatch(o -> IpOrder.CONDITION.equals(o.getCategory()))
                ? dict.items("ILL_STATE", false).stream().collect(Collectors.toMap(DictItem::getItemCode, Function.identity(), (a, b) -> a)) : Map.of();
        List<Long> herbalIds = list.stream().filter(o -> IpOrder.HERBAL.equals(o.getCategory())).map(IpOrder::getId).toList();
        Map<Long, List<IpOrderHerb>> hm = herbalIds.isEmpty() ? Map.of() : herbs.selectList(new LambdaQueryWrapper<IpOrderHerb>()
                .in(IpOrderHerb::getOrderId, herbalIds).orderByAsc(IpOrderHerb::getSortNo)).stream()
                .collect(Collectors.groupingBy(IpOrderHerb::getOrderId));
        Map<String, Drug> herbDrugs = drugs.mapByCodes(hm.values().stream().flatMap(List::stream).map(IpOrderHerb::getDrugCode).distinct().toList());
        Map<Long, Dept> ds = new HashMap<>();
        Map<String, DictItem> ways = list.stream().anyMatch(o -> IpOrder.DISCHARGE.equals(o.getCategory()))
                ? dict.items("DISCHARGE_WAY", false).stream().collect(Collectors.toMap(DictItem::getItemCode, Function.identity(), (a, b) -> a)) : Map.of();
        List<Long> examIds = list.stream().filter(o -> IpOrder.EXAM.equals(o.getCategory())).map(IpOrder::getId).toList();
        RequestExamHook hook = examIds.isEmpty() ? null : exam.getIfAvailable();
        Map<Long, RequestExamHook.ExamStatus> es = hook == null ? Map.of() : hook.status(examIds);
        Map<Long, InpatientExecService.ExecSummary> xs = exec.summaries(list.stream().map(IpOrder::getId).toList());
        List<OrderVO> out = new ArrayList<>();
        for (IpOrder o : list) {
            String nameEn = switch (o.getCategory()) {
                case IpOrder.DRUG -> Optional.ofNullable(dm.get(o.getItemCode())).map(Drug::getNameEn).orElse(null);
                case IpOrder.TREAT, IpOrder.NURSING, IpOrder.EXAM -> Optional.ofNullable(im.get(o.getItemCode())).map(ClinicalItem::getNameEn).orElse(null);
                case IpOrder.DIET -> Optional.ofNullable(diets.get(o.getItemCode())).map(DictItem::getNameEn).orElse(null);
                case IpOrder.CONDITION -> Optional.ofNullable(ills.get(o.getItemCode())).map(DictItem::getNameEn).orElse(null);
                case IpOrder.TRANSFER -> "Transfer: " + en(ds, o.getTargetDeptId()) + " / " + en(ds, o.getTargetWardId());
                case IpOrder.DISCHARGE -> "Discharge (" + Optional.ofNullable(ways.get(o.getDischargeWay())).map(DictItem::getNameEn).orElse("") + ")";
                default -> null;
            };
            Dept td = o.getTargetDeptId() == null ? null : dept(ds, o.getTargetDeptId());
            Dept tw = o.getTargetWardId() == null ? null : dept(ds, o.getTargetWardId());
            Dept ed = o.getExecDeptId() == null ? null : ds.computeIfAbsent(o.getExecDeptId(), id -> {
                try { return depts.get(id); } catch (BizException e) { return null; }
            });
            List<HerbVO> hv = hm.getOrDefault(o.getId(), List.of()).stream().map(h -> new HerbVO(h.getDrugCode(), h.getDrugName(),
                    Optional.ofNullable(herbDrugs.get(h.getDrugCode())).map(Drug::getNameEn).orElse(null), h.getSpec(), h.getDose(), h.getUnit(),
                    h.getQty(), h.getDecoctMethod(), h.getRemark())).toList();
            List<AlertRecord> alerts = o.getAlerts() == null ? List.of() : json.readValue(o.getAlerts(), new TypeReference<List<AlertRecord>>() {});
            Drug d = IpOrder.DRUG.equals(o.getCategory()) && o.getItemCode() != null ? dm.get(o.getItemCode()) : null;
            out.add(new OrderVO(o.getId(), o.getOrderNo(), o.getAdmissionId(), o.getPatientId(), o.getOrderType(), o.getCategory(),
                    o.getGroupId(), o.getSortNo(), o.getItemCode(), o.getItemName(), nameEn, o.getSpec(), o.getDose(), o.getDoseUnit(),
                    o.getRoute(), o.getFrequency(), o.getQty(), o.getUnit(), o.getDays(), o.getHerbForm(), o.getHerbDoses(), o.getDecoction(),
                    o.getHerbFrequency(), o.getHerbUsage(), hv, Integer.valueOf(1).equals(o.getSkinTest()),
                    d == null ? null : d.getAntibacterialLevel(), o.getExecDeptId(), ed == null ? null : ed.getName(),
                    ed == null ? null : ed.getNameEn(), o.getClinicalNote(), o.getStartAt(), o.getStopAt(), o.getStatus(), o.getPharmStatus(),
                    Integer.valueOf(1).equals(o.getPharmPost()), o.getPharmName(), o.getPharmAt(), o.getPharmComment(), o.getDoctorId(),
                    o.getDoctorName(), o.getSubmittedAt(), o.getVerifiedName(), o.getVerifiedAt(), o.getRejectSource(), o.getRejectReason(),
                    o.getRejectedName(), o.getRejectedAt(), o.getStopName(), o.getStopRequestedAt(), o.getStopReason(),
                    o.getStopVerifiedName(), o.getStopVerifiedAt(), o.getCancelName(), o.getCancelledAt(), o.getCancelReason(), alerts,
                    o.getRevision() == null ? 0 : o.getRevision(), o.getRemark(), verifiable(o),
                    es.containsKey(o.getId()) ? es.get(o.getId()).orderId() : null,
                    IpOrder.EXAM.equals(o.getCategory()) ? Optional.ofNullable(im.get(o.getItemCode())).map(ClinicalItem::getRequestType).orElse(null) : null,
                    es.containsKey(o.getId()) ? es.get(o.getId()).status() : null, es.containsKey(o.getId()) ? es.get(o.getId()).barcode() : null,
                    es.containsKey(o.getId()) && es.get(o.getId()).critical(),
                    xs.containsKey(o.getId()) ? xs.get(o.getId()).pending() : 0, xs.containsKey(o.getId()) ? xs.get(o.getId()).done() : 0,
                    xs.containsKey(o.getId()) ? xs.get(o.getId()).lastExecAt() : null, xs.containsKey(o.getId()) ? xs.get(o.getId()).lastExecName() : null,
                    o.getTargetDeptId(), td == null ? null : td.getName(), td == null ? null : td.getNameEn(), o.getTargetWardId(),
                    tw == null ? null : tw.getName(), tw == null ? null : tw.getNameEn(), o.getDischargeWay()));
        }
        return out;
    }

    private Dept dept(Map<Long, Dept> cache, Long id) {
        return cache.computeIfAbsent(id, k -> { try { return depts.get(k); } catch (BizException e) { return null; } });
    }

    private String en(Map<Long, Dept> cache, Long id) {
        Dept d = id == null ? null : dept(cache, id);
        return d == null ? "" : d.getNameEn() == null ? d.getName() : d.getNameEn();
    }
}

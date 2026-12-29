package com.his.ipd;

import com.his.billing.Charge;
import com.his.billing.ChargeService;
import com.his.billing.InpatientAccountService;
import com.his.billing.SettlementService;
import com.his.catalog.CatalogServices;
import com.his.catalog.ChargeItem;
import com.his.catalog.Material;
import com.his.catalog.PriceService;
import com.his.common.exception.BizException;
import com.his.ipd.AdmissionService.AdmissionVO;
import com.his.ipd.IpdEntities.Admission;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 住院费用：费用明细与汇总查询、病区补记账、按明细冲账、一日清单。
 * <p>
 * 费用明细在收费模块（bil_charge，visit_id = 住院记录 id），本服务只通过 ChargeService 读写。
 */
@Service
public class WardFeeService {
    /** 病区补记账可选的费用类别：药品走医嘱和药房，床位费由系统按日计。 */
    private static final Set<String> NO_MANUAL = Set.of("WESTERN", "PATENT", "HERB", "REG", "BED");
    /** 可以记账、冲账的住院状态（结算后不能再改）。 */
    private static final Set<String> WRITABLE = Set.of(Admission.IN_WARD, Admission.DISCHARGED);

    private final AdmissionService admissions;
    private final IpdMappers.AdmissionMapper admissionMapper;
    private final ChargeService charges;
    private final InpatientAccountService accounts;
    private final PriceService prices;
    private final CatalogServices.ChargeItemService chargeItems;
    private final CatalogServices.MaterialService materials;
    private final DeptService depts;
    private final DailyBillingService daily;

    public WardFeeService(AdmissionService admissions, IpdMappers.AdmissionMapper admissionMapper, ChargeService charges,
                          InpatientAccountService accounts, PriceService prices, CatalogServices.ChargeItemService chargeItems,
                          CatalogServices.MaterialService materials, DeptService depts, DailyBillingService daily) {
        this.admissions = admissions; this.admissionMapper = admissionMapper; this.charges = charges; this.accounts = accounts;
        this.prices = prices; this.chargeItems = chargeItems; this.materials = materials; this.depts = depts; this.daily = daily;
    }

    // ------------------------------------------------------------------ 数据结构

    /** 一行费用明细。reversibleQty：还能冲的数量（0 表示不能冲：负数行、已冲完、药品、已结算等）。 */
    public record FeeRow(Long id, LocalDateTime chargeTime, String sourceType, String itemType, String itemCode, String itemName,
                         String itemNameEn, String spec, String unit, BigDecimal qty, BigDecimal unitPrice, BigDecimal amount,
                         String feeCategory, Long execDeptId, String execDeptName, String execDeptNameEn, Long origChargeId,
                         String remark, String operatorName, String status, BigDecimal reversedQty, BigDecimal reversibleQty) {}

    /** 汇总：key 为费用类别或日期。 */
    public record Sum(String key, BigDecimal amount) {}

    /** 费用查询结果：账户（全部费用）+ 区间内的明细与汇总。 */
    public record FeeDetail(AdmissionVO admission, BigDecimal deposit, BigDecimal charges, BigDecimal balance, BigDecimal rangeTotal,
                            List<FeeRow> rows, List<Sum> byCategory, List<Sum> byDay, boolean writable) {}

    public record AddLine(String itemType, String itemCode, BigDecimal qty) {}
    public record AddForm(List<AddLine> lines, String remark) {}
    public record ReverseForm(Long chargeId, BigDecimal qty, String reason) {}

    /** 补记账可选项目。 */
    public record ItemOption(String itemType, String code, String name, String nameEn, String spec, String unit, String feeCategory,
                             BigDecimal unitPrice, int qtyDecimals) {}

    /** 一日清单的一行（同一项目、同一单价合并）。 */
    public record ListRow(String feeCategory, String itemType, String itemCode, String name, String nameEn, String spec, String unit,
                          BigDecimal qty, BigDecimal unitPrice, BigDecimal amount, String remark) {}

    /** 一日清单：当天费用明细、分类汇总，截至当天的累计费用、预交金、余额。 */
    public record DailyList(AdmissionVO admission, LocalDate date, int days, List<ListRow> rows, List<Sum> byCategory,
                            BigDecimal dayTotal, BigDecimal total, BigDecimal deposit, BigDecimal balance) {}

    // ------------------------------------------------------------------ 查询

    /** 病区费用患者列表：在院和已出院待结算的。 */
    public List<AdmissionVO> patients(Long wardId) {
        admissions.checkWardAccess(wardId);
        List<Long> ids = admissionMapper.selectList(new LambdaQueryWrapper<Admission>().eq(Admission::getWardId, wardId)
                .in(Admission::getStatus, WRITABLE).select(Admission::getId)).stream().map(Admission::getId).toList();
        List<AdmissionVO> vos = new ArrayList<>(admissions.views(ids));
        vos.sort(Comparator.comparing((AdmissionVO v) -> !Admission.IN_WARD.equals(v.status()))
                .thenComparing(v -> v.bedNo() == null ? "~" : String.format("%6s", v.bedNo())));
        return vos;
    }

    /** 费用明细与汇总。from / to 为日期（含），为空不限；category 为费用类别。 */
    public FeeDetail detail(Long admissionId, LocalDate from, LocalDate to, String category) {
        checkView(admissionId);
        AdmissionVO a = admissions.view(admissionId);
        List<Charge> all = charges.byVisit(admissionId, null, null);
        Map<Long, BigDecimal> reversed = reversedByOrig(all);
        Map<String, BigDecimal> netByGroup = netByGroup(all);
        boolean writable = WRITABLE.contains(a.status());
        Map<String, String> nameEn = namesEn(all);
        Map<Long, Dept> deptCache = new HashMap<>();
        List<Charge> range = all.stream().filter(c -> inRange(c, from, to)).toList();
        List<FeeRow> rows = range.stream().filter(c -> category == null || category.isBlank() || category.equals(c.getFeeCategory()))
                .map(c -> row(c, reversed, netByGroup, writable, nameEn, deptCache)).toList();
        Map<String, BigDecimal> cat = new TreeMap<>(), day = new TreeMap<>();
        for (Charge c : range) {
            cat.merge(c.getFeeCategory() == null ? "OTHER" : c.getFeeCategory(), c.getAmount(), BigDecimal::add);
            day.merge(c.getChargeTime().toLocalDate().toString(), c.getAmount(), BigDecimal::add);
        }
        InpatientAccountService.Account acc = accounts.account(admissionId);
        BigDecimal rangeTotal = rows.stream().map(FeeRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new FeeDetail(a, acc.deposit(), acc.charges(), acc.balance(), rangeTotal, rows, sums(cat), sums(day), writable);
    }

    /** 一日清单（批量）：指定患者，或病区全部在院患者。 */
    public List<DailyList> dailyLists(Long wardId, List<Long> admissionIds, LocalDate date) {
        if (date == null) date = LocalDate.now().minusDays(1);
        List<Long> ids;
        if (admissionIds != null && !admissionIds.isEmpty()) {
            ids = admissionIds;
            ids.forEach(this::checkView);
        } else if (wardId != null) {
            ids = patients(wardId).stream().map(AdmissionVO::id).toList();
        } else throw new BizException("ipc.selectPatients");
        List<DailyList> out = new ArrayList<>();
        Map<Long, AdmissionVO> vos = admissions.views(ids).stream().collect(Collectors.toMap(AdmissionVO::id, v -> v));
        for (Long id : ids) {
            AdmissionVO a = vos.get(id);
            if (a == null || a.wardInAt() == null || a.wardInAt().toLocalDate().isAfter(date)) continue;
            out.add(dailyList(a, date));
        }
        out.sort(Comparator.comparing((DailyList l) -> l.admission().bedNo() == null ? "~" : String.format("%6s", l.admission().bedNo())));
        return out;
    }

    private DailyList dailyList(AdmissionVO a, LocalDate date) {
        LocalDateTime end = date.plusDays(1).atStartOfDay();
        List<Charge> upTo = charges.byVisit(a.id(), null, end);
        List<Charge> day = upTo.stream().filter(c -> !c.getChargeTime().isBefore(date.atStartOfDay())).toList();
        Map<String, String> nameEn = namesEn(day);
        Map<String, ListRow> merged = new LinkedHashMap<>();
        for (Charge c : day) {
            String k = c.getFeeCategory() + "|" + c.getItemType() + "|" + c.getItemCode() + "|" + c.getUnitPrice().stripTrailingZeros().toPlainString();
            ListRow r = merged.get(k);
            String remark = c.getQty().signum() < 0 ? "REVERSE" : null;
            if (r == null) merged.put(k, new ListRow(c.getFeeCategory(), c.getItemType(), c.getItemCode(), c.getItemName(),
                    nameEn.get(c.getItemType() + ":" + c.getItemCode()), c.getSpec(), c.getUnit(), c.getQty(), c.getUnitPrice(), c.getAmount(), remark));
            else merged.put(k, new ListRow(r.feeCategory(), r.itemType(), r.itemCode(), r.name(), r.nameEn(), r.spec(), r.unit(),
                    r.qty().add(c.getQty()), r.unitPrice(), r.amount().add(c.getAmount()), r.remark() != null ? r.remark() : remark));
        }
        List<ListRow> rows = merged.values().stream().filter(r -> r.qty().signum() != 0 || r.amount().signum() != 0)
                .sorted(Comparator.comparing((ListRow r) -> r.feeCategory() == null ? "~" : r.feeCategory()).thenComparing(ListRow::itemCode))
                .toList();
        Map<String, BigDecimal> cat = new TreeMap<>();
        day.forEach(c -> cat.merge(c.getFeeCategory() == null ? "OTHER" : c.getFeeCategory(), c.getAmount(), BigDecimal::add));
        BigDecimal dayTotal = day.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = upTo.stream().filter(c -> Charge.UNPAID.equals(c.getStatus())).map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        InpatientAccountService.Account acc = accounts.account(a.id());
        // 住院天数：算入不算出，截至清单日期
        LocalDate first = a.wardInAt().toLocalDate();
        LocalDate stop = a.dischargedAt() != null && !a.dischargedAt().toLocalDate().isAfter(date) ? a.dischargedAt().toLocalDate() : date.plusDays(1);
        int days = (int) Math.max(1, java.time.temporal.ChronoUnit.DAYS.between(first, stop));
        return new DailyList(a, date, days, rows, sums(cat), dayTotal, total, acc.deposit(), acc.deposit().subtract(total));
    }

    /** 补记账项目检索：收费项目（药品、挂号类除外）与可收费材料，带当前价格。 */
    public List<ItemOption> items(String keyword) {
        LocalDateTime now = LocalDateTime.now();
        List<ChargeItem> cs = chargeItems.options(keyword, 40, w -> w.notIn("fee_category", NO_MANUAL));
        List<Material> ms = materials.options(keyword, 20, w -> w.eq("billable", 1));
        Map<String, com.his.catalog.Price> cp = prices.pricesAt("CHARGE", cs.stream().map(ChargeItem::getCode).toList(), now);
        Map<String, com.his.catalog.Price> mp = prices.pricesAt("MATERIAL", ms.stream().map(Material::getCode).toList(), now);
        List<ItemOption> out = new ArrayList<>();
        for (ChargeItem c : cs) {
            com.his.catalog.Price p = cp.get(c.getCode());
            if (p == null) continue;
            out.add(new ItemOption("CHARGE", c.getCode(), c.getName(), c.getNameEn(), null, c.getUnit(), c.getFeeCategory(), p.getUnitPrice(),
                    c.getQtyDecimals() == null ? 0 : c.getQtyDecimals()));
        }
        for (Material m : ms) {
            com.his.catalog.Price p = mp.get(m.getCode());
            if (p == null) continue;
            out.add(new ItemOption("MATERIAL", m.getCode(), m.getName(), m.getNameEn(), m.getSpec(), m.getUnit(), "MATERIAL", p.getUnitPrice(),
                    m.getQtyDecimals() == null ? 0 : m.getQtyDecimals()));
        }
        return out.stream().limit(30).toList();
    }

    // ------------------------------------------------------------------ 记账、冲账

    /** 病区补记账（材料、无医嘱的治疗等）。 */
    @Transactional
    public List<FeeRow> add(Long admissionId, AddForm f) {
        Admission a = writableAdmission(admissionId);
        if (f == null || f.lines() == null || f.lines().isEmpty()) throw new BizException("ipc.empty");
        if (f.lines().size() > 30) throw new BizException("ipc.tooMany", 30);
        String remark = BedService.limit(BedService.trim(f.remark()), 200);
        Long batch = IdWorker.getId();
        List<SettlementService.ChargeLine> lines = new ArrayList<>();
        for (AddLine l : f.lines()) {
            if (l == null || l.itemCode() == null || l.itemCode().isBlank()) throw new BizException("error.validation", "itemCode");
            if (l.qty() == null || l.qty().signum() <= 0 || l.qty().compareTo(BigDecimal.valueOf(9999)) > 0) throw new BizException("ipc.badQty");
            String type = l.itemType() == null ? "CHARGE" : l.itemType();
            if ("CHARGE".equals(type)) {
                ChargeItem c = chargeItems.findByCode(l.itemCode().trim());
                if (c == null || c.getStatus() == null || c.getStatus() != 1) throw new BizException("catalog.codeNotFound", l.itemCode());
                if (NO_MANUAL.contains(c.getFeeCategory())) throw new BizException("ipc.itemNotAllowed", c.getName());
            } else if ("MATERIAL".equals(type)) {
                Material m = materials.findByCode(l.itemCode().trim());
                if (m == null || m.getStatus() == null || m.getStatus() != 1) throw new BizException("catalog.codeNotFound", l.itemCode());
                if (!Integer.valueOf(1).equals(m.getBillable())) throw new BizException("ipc.itemNotAllowed", m.getName());
            } else throw new BizException("ipc.itemNotAllowed", l.itemCode());
            lines.add(new SettlementService.ChargeLine(type, l.itemCode().trim(), l.qty(), a.getDeptId(), a.getWardId(), a.getDoctorId(),
                    ChargeService.SOURCE_WARD, batch, null));
        }
        List<Charge> rows = charges.create(a.getPatientId(), a.getId(), lines, remark, operator());
        Set<Long> ids = rows.stream().map(Charge::getId).collect(Collectors.toSet());
        return detail(admissionId, null, null, null).rows().stream().filter(r -> ids.contains(r.id())).toList();
    }

    /** 按明细冲账：必须填原因，可冲部分数量；药品请走退药。 */
    @Transactional
    public FeeRow reverse(Long admissionId, ReverseForm f) {
        Admission a = writableAdmission(admissionId);
        if (f == null || f.chargeId() == null) throw new BizException("error.validation", "chargeId");
        String reason = BedService.limit(BedService.trim(f.reason()), 200);
        if (reason == null) throw new BizException("ipc.reasonRequired");
        Charge c = charges.getOfVisit(f.chargeId(), a.getId());
        if ("DRUG".equals(c.getItemType())) throw new BizException("ipc.drugUseReturn");
        Charge n = charges.reversePartial(c.getId(), a.getId(), f.qty(), reason, operator());
        return detail(admissionId, null, null, null).rows().stream().filter(r -> r.id().equals(n.getId())).findFirst().orElseThrow();
    }

    /** 手工触发按日计费（停机恢复后或测试用；定时任务也会自动补）。admissionId 为空时计全部在院患者。 */
    public DailyBillingService.RunResult runDaily(Long admissionId) {
        if (admissionId == null) return daily.runAll();
        admissions.orderContext(admissionId);
        return daily.run(List.of(admissionId));
    }

    // ------------------------------------------------------------------ 内部

    private Admission writableAdmission(Long admissionId) {
        admissions.orderContext(admissionId);
        Admission a = admissions.get(admissionId);
        admissions.checkWardAccess(a.getWardId());   // 记账只限本病区护士
        if (!WRITABLE.contains(a.getStatus())) throw new BizException("ipc.notWritable");
        return a;
    }

    /** 查看费用的数据范围：住院处（入院登记、押金）全院可查；医生、护士只能查本科室 / 病区。 */
    private void checkView(Long admissionId) {
        SessionUser u = CurrentUser.getOrNull();
        if (u != null && (u.has("ipd:admit") || u.has("ipd:deposit"))) admissions.get(admissionId);
        else admissions.orderContext(admissionId);
    }

    private static String operator() {
        SessionUser u = CurrentUser.getOrNull();
        return u == null ? null : u.displayName();
    }

    private static boolean inRange(Charge c, LocalDate from, LocalDate to) {
        LocalDate d = c.getChargeTime().toLocalDate();
        return (from == null || !d.isBefore(from)) && (to == null || !d.isAfter(to));
    }

    private static String groupKey(Charge c) {
        return c.getSourceType() + "|" + c.getSourceId() + "|" + c.getSourceItemId() + "|" + c.getItemType() + "|" + c.getItemCode();
    }

    private static Map<Long, BigDecimal> reversedByOrig(List<Charge> all) {
        Map<Long, BigDecimal> m = new HashMap<>();
        for (Charge c : all) if (c.getOrigChargeId() != null) m.merge(c.getOrigChargeId(), c.getQty().negate(), BigDecimal::add);
        return m;
    }

    private static Map<String, BigDecimal> netByGroup(List<Charge> all) {
        Map<String, BigDecimal> m = new HashMap<>();
        for (Charge c : all) m.merge(groupKey(c), c.getQty(), BigDecimal::add);
        return m;
    }

    private FeeRow row(Charge c, Map<Long, BigDecimal> reversed, Map<String, BigDecimal> net, boolean writable,
                       Map<String, String> nameEn, Map<Long, Dept> deptCache) {
        BigDecimal rev = c.getQty().signum() > 0 ? reversed.getOrDefault(c.getId(), BigDecimal.ZERO) : BigDecimal.ZERO;
        BigDecimal left = BigDecimal.ZERO;
        if (writable && c.getQty().signum() > 0 && Charge.UNPAID.equals(c.getStatus()) && c.getSettlementId() == null && !"DRUG".equals(c.getItemType())) {
            left = c.getQty().subtract(rev).min(net.getOrDefault(groupKey(c), BigDecimal.ZERO)).max(BigDecimal.ZERO);
        }
        Dept d = c.getExecDeptId() == null ? null : deptCache.computeIfAbsent(c.getExecDeptId(), id -> {
            try { return depts.get(id); } catch (BizException e) { return null; }
        });
        return new FeeRow(c.getId(), c.getChargeTime(), c.getSourceType(), c.getItemType(), c.getItemCode(), c.getItemName(),
                nameEn.get(c.getItemType() + ":" + c.getItemCode()), c.getSpec(), c.getUnit(), c.getQty(), c.getUnitPrice(), c.getAmount(),
                c.getFeeCategory(), c.getExecDeptId(), d == null ? null : d.getName(), d == null ? null : d.getNameEn(), c.getOrigChargeId(),
                c.getRemark(), c.getOperatorName(), c.getStatus(), rev, left);
    }

    private Map<String, String> namesEn(List<Charge> list) {
        Map<String, String> out = new HashMap<>();
        Map<String, Set<String>> byType = new HashMap<>();
        list.forEach(c -> byType.computeIfAbsent(c.getItemType(), k -> new HashSet<>()).add(c.getItemCode()));
        byType.forEach((type, codes) -> {
            if (!PriceService.TYPES.contains(type)) return;
            prices.items(type, codes).forEach((code, i) -> { if (i.nameEn() != null) out.put(type + ":" + code, i.nameEn()); });
        });
        return out;
    }

    private static List<Sum> sums(Map<String, BigDecimal> m) {
        return m.entrySet().stream().map(e -> new Sum(e.getKey(), e.getValue())).toList();
    }
}

package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.catalog.CatalogServices;
import com.his.catalog.PriceService;
import com.his.common.exception.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 费用明细：按收费时刻的有效价格计价。
 * <p>
 * 医生开处方、检查检验申请时生成未缴费明细（不挂结算单），由收费处或诊间结算统一收取（1B 第 4 步）。
 * 业务模块按 sourceType + sourceId 作废或查询自己的费用，不直接读费用表。
 */
@Service
public class ChargeService {
    /** 处方、申请单的费用来源类型。 */
    public static final String SOURCE_RX = "RX", SOURCE_REQ = "REQ";
    /** 住院医嘱的费用来源：sourceId = 医嘱 id，sourceItemId = 执行记录 id（检查为空）。住院费用出院结算前一直是未结（UNPAID）。 */
    public static final String SOURCE_IPO = "IPO";
    /** 住院按日自动计费（床位、护理、诊查）：sourceId = 每日计费记录 id。 */
    public static final String SOURCE_DAY = "DAY";
    /** 病区补记账：sourceId = 一次补记的批号。 */
    public static final String SOURCE_WARD = "WARD";
    /** 住院药房发药：sourceId = 领药单 id，sourceItemId = 领药明细 id；病区退药按明细部分冲销。 */
    public static final String SOURCE_IPR = "IPR";

    private final BillingMappers.ChargeMapper charges;
    private final PriceService prices;
    private final CatalogServices.ChargeItemService chargeItems;
    private final CatalogServices.DrugService drugs;

    public ChargeService(BillingMappers.ChargeMapper charges, PriceService prices, CatalogServices.ChargeItemService chargeItems,
                         CatalogServices.DrugService drugs) {
        this.charges = charges; this.prices = prices; this.chargeItems = chargeItems; this.drugs = drugs;
    }

    /** 药品类别 → 发票项目（FEE_CATEGORY）。 */
    private static final Map<String, String> DRUG_FEE = Map.of("WESTERN", "WESTERN", "PATENT", "PATENT", "HERB_PIECE", "HERB", "HERB_GRANULE", "HERB");

    /** 一行费用的状态（供药房按处方明细判断已缴 / 已退）。 */
    public record ChargeInfo(Long id, Long sourceId, Long sourceItemId, String itemCode, String status, Long settlementId,
                             Long refundSettlementId, BigDecimal amount) {}

    /** 费用汇总：业务单据的缴费状态。UNPAID 未缴 / PAID 已缴 / PARTIAL 部分已缴 / REFUNDED 已退 / CANCELLED 已作废。 */
    public record SourceStatus(String status, BigDecimal amount) {}

    /** 计价一行（不入库）。 */
    Charge price(SettlementService.ChargeLine l, Long patientId, Long visitId, LocalDateTime now) {
        if (l.qty() == null || l.qty().signum() <= 0) throw new BizException("error.validation", "qty");
        PriceService.Quote q = prices.quote(l.itemType(), l.itemCode(), l.qty(), now);
        Charge c = new Charge();
        c.setId(IdWorker.getId());
        c.setPatientId(patientId);
        c.setVisitId(visitId);
        c.setSourceType(l.sourceType());
        c.setSourceId(l.sourceId());
        c.setSourceItemId(l.sourceItemId());
        c.setItemType(l.itemType());
        c.setItemCode(l.itemCode());
        c.setItemName(q.itemName());
        c.setUnit(q.unit());
        c.setQty(l.qty());
        c.setUnitPrice(q.unitPrice());
        c.setAmount(q.amount());
        c.setPriceId(q.priceId());
        if ("CHARGE".equals(l.itemType())) {
            var item = chargeItems.mapByCodes(List.of(l.itemCode())).get(l.itemCode());
            if (item != null) c.setFeeCategory(item.getFeeCategory());
        } else {
            c.setSpec(prices.item(l.itemType(), l.itemCode()).spec());
            if ("DRUG".equals(l.itemType())) {
                var d = drugs.mapByCodes(List.of(l.itemCode())).get(l.itemCode());
                if (d != null) c.setFeeCategory(DRUG_FEE.get(d.getDrugCategory()));
            } else if ("MATERIAL".equals(l.itemType())) c.setFeeCategory("MATERIAL");
        }
        c.setOrderDeptId(l.orderDeptId());
        c.setExecDeptId(l.execDeptId());
        c.setDoctorId(l.doctorId());
        c.setChargeTime(now);
        c.setStatus(Charge.UNPAID);
        return c;
    }

    /** 试算（不入库）：返回每行金额，用于医生开单时显示费用。 */
    /** 计费汇总的一行：科室 + 项目 → 数量、金额。 */
    public record UsageRow(Long deptId, String itemCode, BigDecimal qty, BigDecimal amount) {}

    /** 按科室汇总某类项目（如 MATERIAL）在 [from, to) 内的计费数量（供库房做领用与计费对照）。 */
    public List<UsageRow> usageByDept(String itemType, LocalDateTime from, LocalDateTime to) {
        return charges.usageByDept(itemType, from, to).stream().map(m -> new UsageRow(m.get("dept") == null ? null : ((Number) m.get("dept")).longValue(),
                (String) m.get("code"), dec(m.get("qty")), dec(m.get("amount")))).toList();
    }

    private static BigDecimal dec(Object o) { return o == null ? BigDecimal.ZERO : o instanceof BigDecimal b ? b : new BigDecimal(o.toString()); }

    public List<Charge> quote(Long patientId, Long visitId, List<SettlementService.ChargeLine> lines) {
        LocalDateTime now = LocalDateTime.now();
        return lines.stream().map(l -> price(l, patientId, visitId, now)).toList();
    }

    /** 生成未缴费明细。在调用方事务中执行。 */
    @Transactional
    public List<Charge> create(Long patientId, Long visitId, List<SettlementService.ChargeLine> lines) {
        if (lines == null || lines.isEmpty()) throw new BizException("error.validation", "lines");
        List<Charge> rows = quote(patientId, visitId, lines);
        rows.forEach(charges::insert);
        return rows;
    }

    /** 按指定时刻计价并记为该时刻的费用（住院按日计费补计以前的日子时，按当天的价格、记在当天）。在调用方事务中执行。 */
    @Transactional
    public List<Charge> createAt(Long patientId, Long visitId, List<SettlementService.ChargeLine> lines, LocalDateTime at) {
        if (lines == null || lines.isEmpty()) throw new BizException("error.validation", "lines");
        List<Charge> rows = lines.stream().map(l -> price(l, patientId, visitId, at)).toList();
        rows.forEach(charges::insert);
        return rows;
    }

    /** 生成未缴费明细并记下备注和操作人（病区补记账）。 */
    @Transactional
    public List<Charge> create(Long patientId, Long visitId, List<SettlementService.ChargeLine> lines, String remark, String operatorName) {
        if (lines == null || lines.isEmpty()) throw new BizException("error.validation", "lines");
        List<Charge> rows = quote(patientId, visitId, lines);
        rows.forEach(c -> { c.setRemark(remark); c.setOperatorName(operatorName); charges.insert(c); });
        return rows;
    }

    /** 某次就诊（住院 = 住院记录 id）的全部费用明细（不含已作废），按记账时间。from / to 为空表示不限。 */
    public List<Charge> byVisit(Long visitId, LocalDateTime from, LocalDateTime to) {
        return charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getVisitId, visitId).ne(Charge::getStatus, Charge.CANCELLED)
                .ge(from != null, Charge::getChargeTime, from).lt(to != null, Charge::getChargeTime, to)
                .orderByAsc(Charge::getChargeTime).orderByAsc(Charge::getId));
    }

    /** 按 id 取费用明细。 */
    public List<Charge> byIds(Collection<Long> ids) {
        return ids == null || ids.isEmpty() ? List.of() : charges.selectByIds(ids);
    }

    /** 某次就诊的一行费用。 */
    public Charge getOfVisit(Long chargeId, Long visitId) {
        Charge c = chargeId == null ? null : charges.selectById(chargeId);
        if (c == null || !Objects.equals(c.getVisitId(), visitId) || Charge.CANCELLED.equals(c.getStatus())) throw BizException.notFound("charge");
        return c;
    }

    /**
     * 可冲数量：原明细数量减去已关联冲掉的数量，且不超过同一来源明细、同一项目的净数量（医嘱撤销执行等整笔冲销不关联原明细）。
     */
    public BigDecimal reversibleQty(Charge c) {
        if (c.getQty().signum() <= 0) return BigDecimal.ZERO;
        BigDecimal linked = charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getOrigChargeId, c.getId()).ne(Charge::getStatus, Charge.CANCELLED))
                .stream().map(Charge::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal net = group(c).stream().map(Charge::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
        return c.getQty().add(linked).min(net).max(BigDecimal.ZERO);
    }

    /**
     * 按明细冲账（可冲部分数量）：追加一行负数费用，关联原明细并记下原因、操作人。只能冲未结算的费用。在调用方事务中执行。
     */
    @Transactional
    public Charge reversePartial(Long chargeId, Long visitId, BigDecimal qty, String reason, String operatorName) {
        Charge f = getOfVisit(chargeId, visitId);
        if (f.getQty().signum() <= 0) throw new BizException("billing.notReversible");
        if (!Charge.UNPAID.equals(f.getStatus()) || f.getSettlementId() != null) throw new BizException("billing.chargeNotCancellable");
        if (qty == null || qty.signum() <= 0) throw new BizException("error.validation", "qty");
        BigDecimal left = reversibleQty(f);
        if (left.signum() <= 0) throw new BizException("billing.alreadyReversed");
        if (qty.compareTo(left) > 0) throw new BizException("billing.reverseTooMany", left.stripTrailingZeros().toPlainString());
        BigDecimal leftAmount = f.getAmount().add(charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getOrigChargeId, f.getId())
                .ne(Charge::getStatus, Charge.CANCELLED)).stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        // 冲完剩余数量时按剩余金额冲，避免分次冲账的舍入误差
        BigDecimal amount = qty.compareTo(left) == 0 ? leftAmount : f.getUnitPrice().multiply(qty).setScale(2, java.math.RoundingMode.HALF_UP);
        Charge n = copy(f);
        n.setQty(qty.negate());
        n.setAmount(amount.negate());
        n.setOrigChargeId(f.getId());
        n.setRemark(reason);
        n.setOperatorName(operatorName);
        charges.insert(n);
        return n;
    }

    private List<Charge> group(Charge c) {
        return charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getVisitId, c.getVisitId())
                .eq(Charge::getSourceType, c.getSourceType()).eq(c.getSourceId() != null, Charge::getSourceId, c.getSourceId())
                .isNull(c.getSourceId() == null, Charge::getSourceId)
                .eq(c.getSourceItemId() != null, Charge::getSourceItemId, c.getSourceItemId()).isNull(c.getSourceItemId() == null, Charge::getSourceItemId)
                .eq(Charge::getItemType, c.getItemType()).eq(Charge::getItemCode, c.getItemCode()).ne(Charge::getStatus, Charge.CANCELLED));
    }

    /** 复制一行费用（新 id、当前时间、未缴），用于生成负数冲销行。 */
    private static Charge copy(Charge f) {
        Charge n = new Charge();
        n.setId(IdWorker.getId());
        n.setPatientId(f.getPatientId());
        n.setVisitId(f.getVisitId());
        n.setSourceType(f.getSourceType());
        n.setSourceId(f.getSourceId());
        n.setSourceItemId(f.getSourceItemId());
        n.setItemType(f.getItemType());
        n.setItemCode(f.getItemCode());
        n.setItemName(f.getItemName());
        n.setSpec(f.getSpec());
        n.setUnit(f.getUnit());
        n.setQty(f.getQty());
        n.setUnitPrice(f.getUnitPrice());
        n.setAmount(f.getAmount());
        n.setFeeCategory(f.getFeeCategory());
        n.setPriceId(f.getPriceId());
        n.setOrderDeptId(f.getOrderDeptId());
        n.setExecDeptId(f.getExecDeptId());
        n.setDoctorId(f.getDoctorId());
        n.setChargeTime(LocalDateTime.now());
        n.setStatus(Charge.UNPAID);
        return n;
    }

    /** 作废业务单据的费用：全部未缴费才能作废，否则提示先退费。 */
    @Transactional
    public void cancel(String sourceType, Long sourceId) {
        List<Charge> rows = bySource(sourceType, List.of(sourceId));
        for (Charge c : rows) {
            if (Charge.CANCELLED.equals(c.getStatus())) continue;
            if (!Charge.UNPAID.equals(c.getStatus()) || c.getSettlementId() != null) throw new BizException("billing.chargeNotCancellable");
        }
        for (Charge c : rows) {
            if (Charge.CANCELLED.equals(c.getStatus())) continue;
            c.setStatus(Charge.CANCELLED);
            if (charges.updateById(c) != 1) throw new BizException("error.concurrentUpdate");
        }
    }

    /**
     * 冲销（住院记账费用）：按项目计算净额，净额大于 0 的追加一行负数费用，使该来源明细的净额归零。重复调用不会多冲。
     * sourceItemId 为空时冲销整张单据（sourceId）下来源明细为空的费用。
     */
    @Transactional
    public List<Charge> reverse(String sourceType, Long sourceId, Long sourceItemId) {
        return reverse(sourceType, sourceId, sourceItemId, null, null);
    }

    /** 冲销并记下原因、操作人。 */
    @Transactional
    public List<Charge> reverse(String sourceType, Long sourceId, Long sourceItemId, String reason, String operatorName) {
        List<Charge> rows = charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSourceType, sourceType).eq(Charge::getSourceId, sourceId)
                .eq(sourceItemId != null, Charge::getSourceItemId, sourceItemId).isNull(sourceItemId == null, Charge::getSourceItemId)
                .ne(Charge::getStatus, Charge.CANCELLED));
        Map<String, List<Charge>> by = new LinkedHashMap<>();
        rows.forEach(c -> by.computeIfAbsent(c.getItemType() + ":" + c.getItemCode(), k -> new ArrayList<>()).add(c));
        List<Charge> out = new ArrayList<>();
        for (List<Charge> list : by.values()) {
            BigDecimal qty = list.stream().map(Charge::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal amount = list.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (amount.signum() <= 0 && qty.signum() <= 0) continue;
            Charge f = list.stream().filter(c -> c.getQty().signum() > 0).findFirst().orElse(list.get(0));
            if (f.getSettlementId() != null) throw new BizException("billing.chargeNotCancellable");
            Charge n = copy(f);
            n.setQty(qty.negate());
            n.setAmount(amount.negate());
            n.setRemark(reason);
            n.setOperatorName(operatorName);
            charges.insert(n);
            out.add(n);
        }
        return out;
    }

    /** 某来源下各明细的净额（住院医嘱按执行记录）。 */
    public Map<Long, BigDecimal> netBySourceItem(String sourceType, Collection<Long> sourceIds) {
        Map<Long, BigDecimal> m = new HashMap<>();
        for (Charge c : bySource(sourceType, sourceIds)) {
            if (Charge.CANCELLED.equals(c.getStatus()) || c.getSourceItemId() == null) continue;
            m.merge(c.getSourceItemId(), c.getAmount(), BigDecimal::add);
        }
        return m;
    }

    /** 各业务单据的缴费状态。 */
    public Map<Long, SourceStatus> status(String sourceType, Collection<Long> sourceIds) {
        Map<Long, List<Charge>> by = new HashMap<>();
        bySource(sourceType, sourceIds).forEach(c -> by.computeIfAbsent(c.getSourceId(), k -> new ArrayList<>()).add(c));
        Map<Long, SourceStatus> m = new HashMap<>();
        by.forEach((id, rows) -> {
            List<Charge> live = rows.stream().filter(c -> !Charge.CANCELLED.equals(c.getStatus())).toList();
            BigDecimal amount = live.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            String st;
            if (live.isEmpty()) st = Charge.CANCELLED;
            else if (live.stream().allMatch(c -> Charge.PAID.equals(c.getStatus()))) st = Charge.PAID;
            else if (live.stream().allMatch(c -> Charge.UNPAID.equals(c.getStatus()))) st = Charge.UNPAID;
            else if (live.stream().allMatch(c -> Charge.REFUNDED.equals(c.getStatus()))) st = Charge.REFUNDED;
            else st = "PARTIAL";
            m.put(id, new SourceStatus(st, amount));
        });
        return m;
    }

    /** 业务单据的每行费用（不含已作废）。 */
    public List<ChargeInfo> items(String sourceType, Collection<Long> sourceIds) {
        return bySource(sourceType, sourceIds).stream().filter(c -> !Charge.CANCELLED.equals(c.getStatus())).map(ChargeService::info).toList();
    }

    /** 某张收费结算单收取的费用。 */
    public List<ChargeInfo> paidBy(Long settlementId) {
        return charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSettlementId, settlementId)).stream()
                .map(ChargeService::info).toList();
    }

    /** 某张退费单退掉的费用。 */
    public List<ChargeInfo> refundedBy(Long refundSettlementId) {
        return charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getRefundSettlementId, refundSettlementId)).stream()
                .map(ChargeService::info).toList();
    }

    private static ChargeInfo info(Charge c) {
        return new ChargeInfo(c.getId(), c.getSourceId(), c.getSourceItemId(), c.getItemCode(), c.getStatus(), c.getSettlementId(),
                c.getRefundSettlementId(), c.getAmount());
    }

    private List<Charge> bySource(String sourceType, Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSourceType, sourceType).in(Charge::getSourceId, ids));
    }
}

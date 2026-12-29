package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.AuthService;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 门诊收费（OPD-13 窗口收费）与诊间结算（OPD-12）：列出患者未缴费明细（按就诊、开单分组），
 * 选中后生成待缴费结算单（医保就诊沿用挂号时的医保就诊信息），收现金 / 移动支付沿用结算单接口。
 */
@Service
public class OutpatientChargeService {
    public static final String BIZ_TYPE = "OUTPATIENT";

    private final BillingMappers.ChargeMapper charges;
    private final BillingMappers.SettlementMapper settlements;
    private final SettlementService settlementService;
    private final ParamService params;
    private final AuthService auth;
    private final VisitBillingProvider visits;
    private final Map<String, ChargeSourceDescriber> describers = new HashMap<>();
    private final Map<String, ChargePayableGuard> payable = new HashMap<>();

    public OutpatientChargeService(BillingMappers.ChargeMapper charges, BillingMappers.SettlementMapper settlements, SettlementService settlementService,
                                   ParamService params, AuthService auth, VisitBillingProvider visits, List<ChargeSourceDescriber> describerList,
                                   List<ChargePayableGuard> payableList) {
        this.charges = charges; this.settlements = settlements; this.settlementService = settlementService; this.params = params;
        this.auth = auth; this.visits = visits;
        describerList.forEach(d -> describers.put(d.sourceType(), d));
        payableList.forEach(g -> payable.put(g.sourceType(), g));
    }

    /** 不能收费的单据：类型 → (sourceId → 原因码)。 */
    private Map<String, Map<Long, String>> blocked(List<Charge> rows) {
        Map<String, Map<Long, String>> out = new HashMap<>();
        rows.stream().collect(java.util.stream.Collectors.groupingBy(Charge::getSourceType)).forEach((type, list) -> {
            ChargePayableGuard g = payable.get(type);
            out.put(type, g == null ? Map.of() : g.blocked(list.stream().map(Charge::getSourceId).distinct().toList()));
        });
        return out;
    }

    public record PendingCharge(Long id, String itemType, String itemCode, String itemName, String spec, String unit, BigDecimal qty,
                                BigDecimal unitPrice, BigDecimal amount, LocalDateTime chargeTime) {}

    /** 一张开单（处方 / 申请单）的未缴费明细。 */
    public record SourceGroup(String sourceType, Long sourceId, String kind, String no, String doctorName, BigDecimal amount, List<PendingCharge> charges,
                              String blocked) {}

    /** 一次就诊的未缴费内容；pendingSettlementId 为正在收费（未付完）的结算单，可继续收或取消。 */
    public record VisitGroup(Long visitId, String visitNo, java.time.LocalDate visitDate, String deptName, String deptNameEn, String doctorName,
                             String doctorNameEn, String settleType, BigDecimal amount, List<SourceGroup> sources, List<Long> pendingSettlementIds) {}

    public record CreateForm(Long patientId, Long visitId, List<Long> chargeIds, String settleType) {}

    public record DiscountForm(BigDecimal rate, String reason, String authUsername, String authPassword) {}

    /** 收费页参数：折扣下限（低于 minRate 需主管授权，不能低于 authMinRate）。 */
    public record ChargeSettings(BigDecimal discountMinRate, BigDecimal discountAuthMinRate, boolean invoiceAuto) {}

    public ChargeSettings settings() {
        return new ChargeSettings(new BigDecimal(params.get("bil.discountMinRate", "0.90")), new BigDecimal(params.get("bil.discountAuthMinRate", "0.50")),
                params.getBool("bil.invoiceAuto", true));
    }

    // ------------------------------------------------------------------ 待缴费

    /** 患者的未缴费明细；visitId 不为空时只看这次就诊（诊间结算）。 */
    public List<VisitGroup> pending(Long patientId, Long visitId) {
        if (patientId == null) throw new BizException("error.validation", "patientId");
        List<Charge> rows = charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getPatientId, patientId)
                .eq(visitId != null, Charge::getVisitId, visitId).eq(Charge::getStatus, Charge.UNPAID)
                .in(Charge::getSourceType, ChargeService.SOURCE_RX, ChargeService.SOURCE_REQ).isNull(Charge::getSettlementId)
                .orderByAsc(Charge::getChargeTime).orderByAsc(Charge::getId));
        List<Settlement> open = settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getPatientId, patientId)
                .eq(visitId != null, Settlement::getVisitId, visitId).eq(Settlement::getBizType, BIZ_TYPE)
                .eq(Settlement::getKind, Settlement.CHARGE).in(Settlement::getStatus, Settlement.PENDING, Settlement.SETTLING));
        Map<String, Map<Long, ChargeSourceDescriber.SourceInfo>> info = new HashMap<>();
        rows.stream().collect(java.util.stream.Collectors.groupingBy(Charge::getSourceType))
                .forEach((type, list) -> {
                    ChargeSourceDescriber d = describers.get(type);
                    info.put(type, d == null ? Map.of() : d.describe(list.stream().map(Charge::getSourceId).distinct().toList()));
                });
        Map<String, Map<Long, String>> block = blocked(rows);
        LinkedHashMap<Long, List<Charge>> byVisit = new LinkedHashMap<>();
        rows.forEach(c -> byVisit.computeIfAbsent(c.getVisitId(), k -> new ArrayList<>()).add(c));
        open.forEach(s -> byVisit.computeIfAbsent(s.getVisitId(), k -> new ArrayList<>()));
        List<VisitGroup> out = new ArrayList<>();
        byVisit.forEach((vid, list) -> {
            LinkedHashMap<String, List<Charge>> bySource = new LinkedHashMap<>();
            list.forEach(c -> bySource.computeIfAbsent(c.getSourceType() + ":" + c.getSourceId(), k -> new ArrayList<>()).add(c));
            List<SourceGroup> sources = new ArrayList<>();
            bySource.forEach((k, cs) -> {
                Charge f = cs.get(0);
                ChargeSourceDescriber.SourceInfo si = info.getOrDefault(f.getSourceType(), Map.of()).get(f.getSourceId());
                sources.add(new SourceGroup(f.getSourceType(), f.getSourceId(), si == null ? null : si.kind(), si == null ? null : si.no(),
                        si == null ? null : si.doctorName(), sum(cs), cs.stream().map(OutpatientChargeService::toPending).toList(),
                        block.getOrDefault(f.getSourceType(), Map.of()).get(f.getSourceId())));
            });
            VisitBillingProvider.VisitInfo v = vid == null ? null : visits.info(vid);
            out.add(new VisitGroup(vid, v == null ? null : v.visitNo(), v == null ? null : v.visitDate(), v == null ? null : v.deptName(),
                    v == null ? null : v.deptNameEn(), v == null ? null : v.doctorName(), v == null ? null : v.doctorNameEn(),
                    v == null ? Settlement.SELF : v.settleType(), sum(list), sources,
                    open.stream().filter(s -> Objects.equals(s.getVisitId(), vid)).map(Settlement::getId).toList()));
        });
        out.sort(Comparator.comparing(VisitGroup::visitDate, Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    private static PendingCharge toPending(Charge c) {
        return new PendingCharge(c.getId(), c.getItemType(), c.getItemCode(), c.getItemName(), c.getSpec(), c.getUnit(), c.getQty(),
                c.getUnitPrice(), c.getAmount(), c.getChargeTime());
    }

    private static BigDecimal sum(List<Charge> rows) {
        return rows.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ------------------------------------------------------------------ 生成结算单

    /** 选中的明细生成待缴费结算单。settleType = INSURANCE 时就诊必须是医保挂号。 */
    public SettlementService.SettlementVO create(CreateForm f) {
        if (f.patientId() == null || f.visitId() == null) throw new BizException("error.validation", "visitId");
        VisitBillingProvider.VisitInfo v = visits.info(f.visitId());
        if (!f.patientId().equals(v.patientId())) throw new BizException("billing.chargeMismatch");
        boolean insurance = Settlement.INSURANCE.equals(f.settleType());
        if (insurance && v.ins() == null) throw new BizException("billing.visitNotInsured");
        if (f.chargeIds() != null && !f.chargeIds().isEmpty()) {
            List<Charge> rows = charges.selectByIds(f.chargeIds());
            blocked(rows).forEach((type, m) -> rows.stream().filter(c -> type.equals(c.getSourceType()) && m.containsKey(c.getSourceId())).findFirst()
                    .ifPresent(c -> { throw new BizException("billing.chargeBlocked", c.getItemName()); }));
        }
        Settlement s = settlementService.prepareCharges(BIZ_TYPE, f.patientId(), f.visitId(), f.chargeIds(), insurance ? v.ins() : null, "门诊收费");
        return settlementService.view(s.getId());
    }

    // ------------------------------------------------------------------ 折扣

    /**
     * 折扣：折扣率不低于 bil.discountMinRate 时收费员直接给；更低需要有"授权超限折扣"权限的主管当场输入账号口令，
     * 且不低于 bil.discountAuthMinRate。rate = 1 取消折扣。
     */
    public SettlementService.SettlementVO discount(Long settlementId, DiscountForm f) {
        SessionUser u = CurrentUser.get();
        if (!u.has("billing:discount")) throw new BizException(org.springframework.http.HttpStatus.FORBIDDEN, "error.forbidden");
        Settlement s = settlementService.get(settlementId);
        if (!BIZ_TYPE.equals(s.getBizType())) throw new BizException("billing.discountNotAllowed");
        BigDecimal rate = f.rate();
        if (rate == null) throw new BizException("error.validation", "rate");
        BigDecimal min = new BigDecimal(params.get("bil.discountMinRate", "0.90"));
        BigDecimal authMin = new BigDecimal(params.get("bil.discountAuthMinRate", "0.50"));
        Long authId = null;
        String authName = null;
        if (rate.compareTo(min) < 0) {
            if (rate.compareTo(authMin) < 0) throw new BizException("billing.discountBelowAuthMin", authMin);
            if (f.authUsername() == null || f.authUsername().isBlank()) throw new BizException("billing.discountNeedsAuth", min);
            AuthService.Authorizer a = auth.authorize(f.authUsername(), f.authPassword(), "billing:discount:auth");
            authId = a.userId();
            authName = a.displayName();
        }
        return settlementService.discount(settlementId, rate, f.reason(), authId, authName);
    }
}

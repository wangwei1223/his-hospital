package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.BillingEntities.Invoice;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.patient.Patient;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 收费记录查询：按日期、患者、单号、业务类型、状态；没有"查看全部"权限时只看自己收的。 */
@Service
public class SettlementQueryService {
    private final BillingMappers.SettlementMapper settlements;
    private final BillingMappers.InvoiceMapper invoices;
    private final PatientService patients;

    public SettlementQueryService(BillingMappers.SettlementMapper settlements, BillingMappers.InvoiceMapper invoices, PatientService patients) {
        this.settlements = settlements; this.invoices = invoices; this.patients = patients;
    }

    public record Row(Long id, String settleNo, String kind, Long origSettlementId, String bizType, String settleType, String status,
                      Long patientId, String patientName, String patientNo, BigDecimal totalAmount, BigDecimal discountAmount,
                      BigDecimal insurancePay, BigDecimal selfPay, String cashierName, LocalDateTime settledAt, LocalDateTime createdAt,
                      String invoiceNo, String invoiceStatus, Long dailyCloseId) {}

    /** 打印单据用的患者抬头（姓名、病历号、性别、出生日期、年龄），收费记录权限即可取，不需要患者档案权限。 */
    public record PrintPatient(String name, String patientNo, String genderCode, LocalDate birthDate, String age) {}

    public PrintPatient printPatient(Long settlementId) {
        Settlement s = settlements.selectById(settlementId);
        if (s == null) throw BizException.notFound("settlement");
        Patient p = patients.mapByIds(List.of(s.getPatientId())).get(s.getPatientId());
        if (p == null) return new PrintPatient("", "", null, null, null);
        return new PrintPatient(p.getName(), p.getPatientNo(), p.getGenderCode(), p.getBirthDate(), PatientService.age(p.getBirthDate()));
    }

    public PageResult<Row> page(PageQuery q, LocalDate from, LocalDate to, String keyword, String bizType, String kind, String status,
                                Long patientId, boolean all) {
        LambdaQueryWrapper<Settlement> w = new LambdaQueryWrapper<Settlement>()
                .ge(from != null, Settlement::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, Settlement::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .eq(bizType != null && !bizType.isBlank(), Settlement::getBizType, bizType)
                .eq(kind != null && !kind.isBlank(), Settlement::getKind, kind)
                .eq(status != null && !status.isBlank(), Settlement::getStatus, status)
                .eq(patientId != null, Settlement::getPatientId, patientId)
                .and(!all, x -> x.eq(Settlement::getCashierId, CurrentUser.get().userId()).or().eq(Settlement::getCreatedBy, CurrentUser.get().userId()))
                .orderByDesc(Settlement::getCreatedAt);
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            List<Long> pids = patients.search(new PageQuery(), k).records().stream().map(p -> p.id()).toList();
            w.and(x -> {
                x.eq(Settlement::getSettleNo, k.toUpperCase());
                if (!pids.isEmpty()) x.or().in(Settlement::getPatientId, pids);
            });
        }
        var page = settlements.selectPage(q.toPage(), w);
        List<Settlement> rows = page.getRecords();
        Map<Long, Patient> ps = patients.mapByIds(rows.stream().map(Settlement::getPatientId).distinct().toList());
        Set<Long> sids = new HashSet<>();
        rows.forEach(s -> sids.add(Settlement.REFUND.equals(s.getKind()) ? s.getOrigSettlementId() : s.getId()));
        Map<Long, Invoice> inv = new HashMap<>();
        if (!sids.isEmpty()) {
            for (Invoice i : invoices.selectList(new LambdaQueryWrapper<Invoice>().in(Invoice::getSettlementId, sids)
                    .eq(Invoice::getInvoiceType, Invoice.BLUE).orderByAsc(Invoice::getCreatedAt))) inv.put(i.getSettlementId(), i);
        }
        return PageResult.of(page, rows.stream().map(s -> {
            Patient p = ps.get(s.getPatientId());
            Invoice i = Settlement.REFUND.equals(s.getKind()) ? null : inv.get(s.getId());
            return new Row(s.getId(), s.getSettleNo(), s.getKind(), s.getOrigSettlementId(), s.getBizType(), s.getSettleType(), s.getStatus(),
                    s.getPatientId(), p == null ? null : p.getName(), p == null ? null : p.getPatientNo(), s.getTotalAmount(), s.getDiscountAmount(),
                    s.getFundPay().add(s.getAcctPay()), s.getSelfPay(), s.getCashierName(), s.getSettledAt(), s.getCreatedAt(),
                    i == null ? null : i.getInvoiceNo(), i == null ? null : i.getStatus(), s.getDailyCloseId());
        }).toList());
    }
}

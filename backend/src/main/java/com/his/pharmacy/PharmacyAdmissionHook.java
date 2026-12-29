package com.his.pharmacy;

import com.his.ipd.AdmissionHook;
import com.his.pharmacy.IpPharmacyEntities.IpReqItem;
import com.his.pharmacy.IpPharmacyEntities.IpReturnItem;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 药房侧的转出 / 出院核对：领药单待发药、退药单待确认的阻断（药品去向未定）；可退未退的药品提醒。
 */
@Component
@Order(20)
public class PharmacyAdmissionHook implements AdmissionHook {
    private static final int MAX = 20;
    private final IpDispenseService service;

    public PharmacyAdmissionHook(IpDispenseService service) { this.service = service; }

    @Override
    public List<Issue> transferIssues(Long admissionId, LocalDateTime at) { return issues(admissionId); }

    @Override
    public List<Issue> dischargeIssues(Long admissionId, LocalDateTime at) { return issues(admissionId); }

    private List<Issue> issues(Long admissionId) {
        List<Issue> out = new ArrayList<>();
        List<IpReqItem> pending = service.pendingItems(admissionId);
        if (!pending.isEmpty()) out.add(Issue.block("PENDING_DISPENSE",
                first(pending.stream().map(i -> i.getDrugName() + " " + qty(i.getQty()) + nz(i.getUnit())).toList()), pending.size()));
        List<IpReturnItem> rets = service.pendingReturnItems(admissionId);
        if (!rets.isEmpty()) out.add(Issue.block("PENDING_RETURN",
                first(rets.stream().map(i -> i.getDrugName() + " " + qty(i.getQty()) + nz(i.getUnit())).toList()), rets.size()));
        Map<IpReqItem, BigDecimal> returnable = service.returnableOf(admissionId);
        if (!returnable.isEmpty()) out.add(Issue.warn("RETURNABLE_DRUGS",
                first(returnable.entrySet().stream().map(e -> e.getKey().getDrugName() + " " + qty(e.getValue()) + nz(e.getKey().getUnit())).toList()),
                returnable.size()));
        return out;
    }

    private static List<String> first(List<String> l) { return l.size() <= MAX ? l : l.subList(0, MAX); }
    private static String qty(BigDecimal q) { return q == null ? "" : q.stripTrailingZeros().toPlainString(); }
    private static String nz(String s) { return s == null ? "" : s; }
}

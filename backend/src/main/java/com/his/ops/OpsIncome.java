package com.his.ops;

import com.his.billing.BillingStatsService.IncomeRow;
import com.his.emg.EmgAdminService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 运营报表的收入 = 收费系统收入 + 已入账的应急收费（EMG-04，来源 EMG，计入门诊）。 */
@Component
public class OpsIncome {
    public static final String SOURCE_EMG = "EMG";
    private final EmgAdminService emg;

    public OpsIncome(EmgAdminService emg) { this.emg = emg; }

    public List<IncomeRow> withEmergency(List<IncomeRow> billing, LocalDate from, LocalDate to) {
        List<EmgAdminService.IncomeRow> extra = emg.income(from, to);
        if (extra.isEmpty()) return billing;
        List<IncomeRow> out = new ArrayList<>(billing);
        for (EmgAdminService.IncomeRow r : extra)
            out.add(new IncomeRow(r.day(), "OP", SOURCE_EMG, r.deptId(), r.execDeptId(), r.doctorId(), r.feeCategory(), r.itemType(), r.itemCode(), r.itemName(),
                    r.qty(), r.amount(), BigDecimal.ZERO));
        return out;
    }
}

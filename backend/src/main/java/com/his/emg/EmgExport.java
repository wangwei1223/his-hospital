package com.his.emg;

import com.his.common.i18n.Messages;
import com.his.common.report.Xlsx;
import com.his.emg.EmgAdminService.Recon;
import com.his.emg.EmgAdminService.ReconRow;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 应急对账导出 Excel：收费员 × 支付方式（应急申报 / 主系统收到 / 已入账）、缺号清单。 */
@Component
public class EmgExport {
    private final Messages messages;

    public EmgExport(Messages messages) { this.messages = messages; }

    private String t(String key, Object... args) { return messages.get(key, args); }

    public byte[] recon(Recon r) {
        List<String> heads = List.of(t("emg.x.cashier"), t("emg.x.payMethod"), t("emg.x.declaredPaid"), t("emg.x.receivedPaid"), t("emg.x.postedPaid"),
                t("emg.x.declaredRefund"), t("emg.x.receivedRefund"), t("emg.x.result"));
        List<Integer> widths = List.of(14, 12, 18, 18, 18, 18, 18, 10);
        List<List<Object>> rows = new ArrayList<>();
        BigDecimal dp = BigDecimal.ZERO, rp = BigDecimal.ZERO, pp = BigDecimal.ZERO, dr = BigDecimal.ZERO, rr = BigDecimal.ZERO;
        for (ReconRow x : r.rows()) {
            rows.add(Arrays.asList(x.cashierName(), t("emg.pay." + x.payMethod()), x.declaredPaid() + " (" + x.declaredPaidCount() + ")",
                    x.receivedPaid() + " (" + x.receivedPaidCount() + ")", x.postedPaid() + " (" + x.postedPaidCount() + ")",
                    x.declaredRefund() + " (" + x.declaredRefundCount() + ")", x.receivedRefund() + " (" + x.receivedRefundCount() + ")",
                    t(x.match() ? "emg.x.match" : "emg.x.mismatch")));
            dp = dp.add(x.declaredPaid()); rp = rp.add(x.receivedPaid()); pp = pp.add(x.postedPaid()); dr = dr.add(x.declaredRefund()); rr = rr.add(x.receivedRefund());
        }
        List<Object> total = Arrays.asList(t("emg.x.total"), "", dp, rp, pp, dr, rr, t(r.balanced() ? "emg.x.match" : "emg.x.mismatch"));
        String title = t("emg.x.reconTitle", r.serverCode(), r.issuedCount(), r.receivedCount(), r.postedCount(), r.gapCount());
        Xlsx x = new Xlsx().add(Xlsx.table(t("emg.x.reconSheet"), title, heads, widths, rows, total));
        List<List<Object>> gaps = new ArrayList<>();
        for (String g : r.gaps()) gaps.add(List.of(g));
        x.add(Xlsx.table(t("emg.x.gapSheet"), t("emg.x.gapTitle", r.billMin() == null ? "" : r.billMin(), r.billMax() == null ? "" : r.billMax(), r.gapCount()),
                List.of(t("emg.x.billNo")), List.of(24), gaps, null));
        return x.bytes();
    }
}

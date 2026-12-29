package com.his.store;

import com.his.common.exception.BizException;
import com.his.common.i18n.Messages;
import com.his.common.report.StockLedger;
import com.his.store.StoreEntities.StockLog;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 库房库存预警（效期、上下限、供应商证照）与进销存汇总。 */
@Service
public class StoreReportService {
    private final StoreAccess access;
    private final StoreStockService stock;
    private final StorePlanService plans;
    private final SupplierService suppliers;
    private final StoreItems items;
    private final StoreMappers.StatMapper stat;
    private final Messages messages;

    public StoreReportService(StoreAccess access, StoreStockService stock, StorePlanService plans, SupplierService suppliers, StoreItems items,
                              StoreMappers.StatMapper stat, Messages messages) {
        this.access = access; this.stock = stock; this.plans = plans; this.suppliers = suppliers; this.items = items; this.stat = stat;
        this.messages = messages;
    }

    /** expired 已过期仍有库存、near 近效期、low 低于下限、over 超出上限、licenses 供应商许可证临近到期 / 已过期 / 未登记。 */
    public record AlertVO(Long storeId, String itemKind, List<StoreStockService.LotVO> expired, List<StoreStockService.LotVO> near,
                          List<StorePlanService.LimitVO> low, List<StorePlanService.LimitVO> over, List<SupplierService.SupplierVO> licenses) {}

    public AlertVO alerts(Long storeId, String kind) {
        List<StoreStockService.LotVO> lots = stock.expiring(storeId, kind);   // 含库房权限校验
        List<StorePlanService.LimitVO> lim = plans.limits(storeId, kind, null);
        return new AlertVO(storeId, kind,
                lots.stream().filter(l -> "EXPIRED".equals(l.expiryState())).toList(),
                lots.stream().filter(l -> "NEAR".equals(l.expiryState())).toList(),
                lim.stream().filter(l -> "LOW".equals(l.state())).toList(),
                lim.stream().filter(l -> "OVER".equals(l.state())).toList(),
                suppliers.licenseAlerts(kind));
    }

    /** 库房进销存分类：采购入库 / 药房退库 / 科室退库 / 出库到药房（含被拒收退回）/ 科室领用（含被拒收退回）/ 退供应商 / 报损 / 盘点损益。 */
    static final List<StockLedger.Category> LEDGER = List.of(
            new StockLedger.Category("IN", "IN", Set.of(StockLog.IN)),
            new StockLedger.Category("RET", "IN", Set.of(StockLog.RET)),
            new StockLedger.Category("DRET", "IN", Set.of(StockLog.DRET)),
            new StockLedger.Category("OUT", "OUT", Set.of(StockLog.OUT, StockLog.OUT_BACK)),
            new StockLedger.Category("DOUT", "OUT", Set.of(StockLog.DOUT, StockLog.DOUT_BACK)),
            new StockLedger.Category("SRET", "OUT", Set.of(StockLog.SRET)),
            new StockLedger.Category("LOSS", "OUT", Set.of(StockLog.LOSS)),
            new StockLedger.Category("CHECK", "BOTH", Set.of(StockLog.CHECK)));

    public StockLedger.Report ledger(Long storeId, String kind, LocalDate from, LocalDate to) {
        access.require(storeId, kind);
        checkPeriod(from, to);
        LocalDateTime f = from.atStartOfDay(), t = to.plusDays(1).atStartOfDay();
        List<StockLedger.Raw> open = stat.ledgerOpen(storeId, kind, f).stream()
                .map(m -> new StockLedger.Raw((String) m.get("code"), null, StorePlanService.num(m.get("qty")), StorePlanService.num(m.get("cost")))).toList();
        List<StockLedger.Raw> period = stat.ledgerPeriod(storeId, kind, f, t).stream()
                .map(m -> new StockLedger.Raw((String) m.get("code"), (String) m.get("type"), StorePlanService.num(m.get("qty")),
                        StorePlanService.num(m.get("cost")))).toList();
        return StockLedger.build(storeId, access.deptLabel(storeId), kind, from, to, LEDGER, open, period, codes -> {
            Map<String, StockLedger.Item> m = new HashMap<>();
            items.map(kind, codes).forEach((k, i) -> m.put(k, new StockLedger.Item(i.name(), i.nameEn(), i.spec(), i.unit())));
            return m;
        });
    }

    public byte[] ledgerXlsx(StockLedger.Report r) {
        boolean en = "en".equals(LocaleContextHolder.getLocale().getLanguage());
        return StockLedger.xlsx(r, messages::get, en, messages::get);
    }

    public String ledgerFileName(StockLedger.Report r) {
        return messages.get("ledger.file", r.deptName(), String.valueOf(r.from()), String.valueOf(r.to())) + ".xlsx";
    }

    static void checkPeriod(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) throw new BizException("store.invalidPeriod");
        if (to.isAfter(from.plusDays(366))) throw new BizException("store.periodTooLong", 366);
    }
}

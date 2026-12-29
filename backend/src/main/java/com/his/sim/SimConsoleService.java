package com.his.sim;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.his.catalog.CatalogEntity;
import com.his.catalog.CatalogServices.ChargeItemService;
import com.his.catalog.CatalogServices.DrugService;
import com.his.catalog.CatalogServices.MaterialService;
import com.his.catalog.ChargeItem;
import com.his.catalog.CodeMap;
import com.his.catalog.CodeMapService;
import com.his.catalog.Drug;
import com.his.catalog.Material;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.sim.einvoice.SimEInvoice;
import com.his.sim.insurance.SimIns;
import com.his.sim.payment.PaymentSimulator;
import com.his.sim.payment.SimPay;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

/**
 * 模拟服务管理：维护模拟参保人员与医保目录、查看模拟端的结算/订单/发票、模拟用户支付。
 * 这些都是"对方系统"的数据，只在模拟模式下有意义。
 */
@Service
public class SimConsoleService {
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private final SimIns.PersonMapper persons;
    private final SimIns.CatalogMapper catalog;
    private final SimIns.SettleMapper settles;
    private final SimPay.OrderMapper orders;
    private final SimPay.RefundMapper refunds;
    private final SimEInvoice.SimEInvoiceMapper invoices;
    private final PaymentSimulator paySim;
    private final CodeMapService codeMaps;
    private final ChargeItemService charges;
    private final DrugService drugs;
    private final MaterialService materials;

    public SimConsoleService(SimIns.PersonMapper persons, SimIns.CatalogMapper catalog, SimIns.SettleMapper settles,
                             SimPay.OrderMapper orders, SimPay.RefundMapper refunds, SimEInvoice.SimEInvoiceMapper invoices,
                             PaymentSimulator paySim, CodeMapService codeMaps, ChargeItemService charges, DrugService drugs,
                             MaterialService materials) {
        this.persons = persons; this.catalog = catalog; this.settles = settles; this.orders = orders; this.refunds = refunds;
        this.invoices = invoices; this.paySim = paySim; this.codeMaps = codeMaps; this.charges = charges; this.drugs = drugs;
        this.materials = materials;
    }

    // ------------------------------------------------------------------ 医保：参保人员

    public List<SimIns.Person> persons() {
        return persons.selectList(new LambdaQueryWrapper<SimIns.Person>().orderByAsc(SimIns.Person::getPsnNo));
    }

    public record PersonForm(String certno, String psnName, String gend, LocalDate brdy, String insutype, String psnType,
                             String empName, BigDecimal acctBalc, String insuStas, String remark) {}

    private static final Set<String> INSUTYPES = Set.of("310", "390");
    private static final Set<String> PSN_TYPES = Set.of("11", "21", "1501", "1502");

    private static void check(boolean ok, String field) { if (!ok) throw new BizException("error.validation", field); }

    @Transactional
    public SimIns.Person savePerson(Long id, PersonForm f) {
        String cert = f.certno() == null ? "" : f.certno().trim().toUpperCase();
        check(cert.matches("\\d{17}[\\dX]"), "certno");
        check(f.psnName() != null && !f.psnName().isBlank() && f.psnName().length() <= 50, "psnName");
        check("1".equals(f.gend()) || "2".equals(f.gend()), "gend");
        check(f.brdy() != null && !f.brdy().isAfter(LocalDate.now()), "brdy");
        check(INSUTYPES.contains(f.insutype()), "insutype");
        check(PSN_TYPES.contains(f.psnType()), "psnType");
        check(f.acctBalc() != null && f.acctBalc().signum() >= 0 && f.acctBalc().scale() <= 2, "acctBalc");
        check("1".equals(f.insuStas()) || "2".equals(f.insuStas()), "insuStas");
        SimIns.Person p;
        if (id == null) {
            if (persons.exists(new LambdaQueryWrapper<SimIns.Person>().eq(SimIns.Person::getCertno, cert))) throw new BizException("error.duplicate");
            p = new SimIns.Person();
            long n = persons.selectCount(null) + 1;
            String seq;
            do { seq = String.format("%014d", n++); }
            while (persons.exists(new LambdaQueryWrapper<SimIns.Person>().eq(SimIns.Person::getPsnNo, "440305" + seq)));
            p.setPsnNo("440305" + seq);
            p.setCardSn("SIMCARD" + seq.substring(8));
            p.setEcardNo("SIMEC" + String.format("%016d", Long.parseLong(seq)));
            p.setInsuplcAdmdvs("440305");
            p.setAccDedc(ZERO); p.setAccPool(ZERO);
        } else {
            p = persons.selectById(id);
            if (p == null) throw BizException.notFound("simPerson");
            if (persons.exists(new LambdaQueryWrapper<SimIns.Person>().eq(SimIns.Person::getCertno, cert).ne(SimIns.Person::getId, id)))
                throw new BizException("error.duplicate");
        }
        p.setCertno(cert); p.setPsnName(f.psnName().trim()); p.setGend(f.gend()); p.setBrdy(f.brdy());
        p.setInsutype(f.insutype()); p.setPsnType(f.psnType()); p.setEmpName(f.empName()); p.setAcctBalc(f.acctBalc());
        p.setInsuStas(f.insuStas()); p.setRemark(f.remark());
        if (id == null) persons.insert(p); else persons.updateById(p);
        return p;
    }

    /** 清零本年累计（起付线、统筹支付），便于反复演练。 */
    @Transactional
    public void resetAccumulation(Long id) {
        SimIns.Person p = persons.selectById(id);
        if (p == null) throw BizException.notFound("simPerson");
        p.setAccYear(LocalDate.now().getYear()); p.setAccDedc(ZERO); p.setAccPool(ZERO);
        persons.updateById(p);
    }

    // ------------------------------------------------------------------ 医保：目录

    public PageResult<SimIns.CatalogItem> catalog(PageQuery q, String keyword) {
        var w = new LambdaQueryWrapper<SimIns.CatalogItem>().orderByAsc(SimIns.CatalogItem::getMedListCodg);
        if (keyword != null && !keyword.isBlank())
            w.and(x -> x.like(SimIns.CatalogItem::getMedListCodg, keyword.trim()).or().like(SimIns.CatalogItem::getName, keyword.trim()));
        Page<SimIns.CatalogItem> p = catalog.selectPage(q.toPage(), w);
        return PageResult.of(p, p.getRecords());
    }

    public record CatalogForm(String chrgitmLv, BigDecimal selfpayProp, BigDecimal pricUplmtAmt) {}

    @Transactional
    public SimIns.CatalogItem saveCatalog(Long id, CatalogForm f) {
        SimIns.CatalogItem c = catalog.selectById(id);
        if (c == null) throw BizException.notFound("simCatalog");
        check(Set.of("01", "02", "03").contains(f.chrgitmLv()), "chrgitmLv");
        check(f.selfpayProp() != null && f.selfpayProp().signum() >= 0 && f.selfpayProp().compareTo(BigDecimal.ONE) <= 0, "selfpayProp");
        check(f.pricUplmtAmt() == null || f.pricUplmtAmt().signum() > 0, "pricUplmtAmt");
        c.setChrgitmLv(f.chrgitmLv()); c.setSelfpayProp(f.selfpayProp()); c.setPricUplmtAmt(f.pricUplmtAmt());
        catalog.updateById(c);
        return c;
    }

    public record SyncResult(int created, int updated) {}

    /**
     * 按院内的医保编码映射同步模拟目录（相当于医保局下发目录后院内完成了对照）。
     * 等级取院内医保类别：甲 01 / 乙 02 / 丙或未设置 03；已有条目只在等级变化时重置自付比例，限价保留。
     */
    @Transactional
    public SyncResult syncCatalog() {
        int[] n = {0, 0};
        sync("CHARGE", "NHSA-SERVICE", "201", charges::mapByCodes, ChargeItem::getInsuranceClass, new BigDecimal("0.10"), n);
        sync("DRUG", "NHSA-DRUG", "101", drugs::mapByCodes, Drug::getInsuranceClass, new BigDecimal("0.10"), n);
        sync("MATERIAL", "NHSA-MATERIAL", "301", materials::mapByCodes, Material::getInsuranceClass, new BigDecimal("0.20"), n);
        return new SyncResult(n[0], n[1]);
    }

    private <T extends CatalogEntity> void sync(String type, String system, String listType, Function<Collection<String>, Map<String, T>> load,
                                               Function<T, String> cls, BigDecimal bProp, int[] n) {
        List<CodeMap> maps = codeMaps.activeDefaults(type, system);
        Map<String, T> items = load.apply(maps.stream().map(CodeMap::getInternalCode).toList());
        for (CodeMap m : maps) {
            T item = items.get(m.getInternalCode());
            if (item == null) continue;
            String c = cls.apply(item);
            String lv = "A".equals(c) ? "01" : "B".equals(c) ? "02" : "03";
            BigDecimal prop = "01".equals(lv) ? BigDecimal.ZERO : "02".equals(lv) ? bProp : BigDecimal.ONE;
            SimIns.CatalogItem e = catalog.selectOne(new LambdaQueryWrapper<SimIns.CatalogItem>().eq(SimIns.CatalogItem::getMedListCodg, m.getExternalCode()));
            if (e == null) {
                e = new SimIns.CatalogItem();
                e.setMedListCodg(m.getExternalCode()); e.setName(item.getName()); e.setListType(listType);
                e.setChrgitmLv(lv); e.setSelfpayProp(prop);
                catalog.insert(e);
                n[0]++;
            } else if (!lv.equals(e.getChrgitmLv()) || !Objects.equals(item.getName(), e.getName())) {
                if (!lv.equals(e.getChrgitmLv())) { e.setChrgitmLv(lv); e.setSelfpayProp(prop); }
                e.setName(item.getName());
                catalog.updateById(e);
                n[1]++;
            }
        }
    }

    public List<SimIns.Settle> settlements(int limit) {
        return settles.selectList(new LambdaQueryWrapper<SimIns.Settle>().orderByDesc(SimIns.Settle::getId).last("LIMIT " + Math.min(limit, 200)));
    }

    // ------------------------------------------------------------------ 支付

    public List<SimPay.Order> payOrders(int limit) { return paySim.recent(limit); }

    public List<SimPay.Refund> refunds(int limit) {
        return refunds.selectList(new LambdaQueryWrapper<SimPay.Refund>().orderByDesc(SimPay.Refund::getId).last("LIMIT " + Math.min(limit, 200)));
    }

    public void simulatePay(String tradeNo, String channel) {
        check(Set.of("WECHAT", "ALIPAY", "UNIONPAY").contains(channel), "channel");
        SimPay.Order o = orders.selectOne(new LambdaQueryWrapper<SimPay.Order>().eq(SimPay.Order::getTradeNo, tradeNo));
        if (o == null) throw BizException.notFound("simPayOrder");
        if (!"NOTPAY".equals(o.getState()) && !"USERPAYING".equals(o.getState())) throw new BizException("sim.payStateInvalid", o.getState());
        paySim.pay(tradeNo, channel);
    }

    public void simulateFail(String tradeNo) { paySim.fail(tradeNo); }

    // ------------------------------------------------------------------ 发票

    public List<SimEInvoice> invoices(int limit) {
        return invoices.selectList(new LambdaQueryWrapper<SimEInvoice>()
                .select(SimEInvoice.class, f -> !f.getColumn().equals("items_json"))
                .orderByDesc(SimEInvoice::getId).last("LIMIT " + Math.min(limit, 200)));
    }

    public SimEInvoice invoice(Long id) {
        SimEInvoice e = invoices.selectById(id);
        if (e == null) throw BizException.notFound("simInvoice");
        return e;
    }
}

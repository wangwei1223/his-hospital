package com.his.sim.insurance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.ext.ExtSystem;
import com.his.sim.SimSettings;
import com.his.sim.Simulator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 医保模拟服务：模拟国家医保信息平台的人员查询、门诊挂号、费用上传、预结算/结算/撤销、结算查询、对总账、签到。
 * 在独立事务中处理（医保端的数据不会因为院内业务回滚而回滚，这正是对账要解决的问题）。
 */
@Component
public class InsuranceSimulator implements Simulator {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter ID = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private final JsonMapper json;
    private final SimSettings settings;
    private final SimIns.PersonMapper persons;
    private final SimIns.CatalogMapper catalog;
    private final SimIns.VisitMapper visits;
    private final SimIns.FeeMapper fees;
    private final SimIns.SettleMapper settles;
    private final TransactionTemplate tx;
    /** 签到：操作员|日期 → 签到编号。医保端重启后失效，客户端会重新签到。 */
    private final Map<String, String> signs = new ConcurrentHashMap<>();

    public InsuranceSimulator(JsonMapper json, SimSettings settings, SimIns.PersonMapper persons, SimIns.CatalogMapper catalog,
                              SimIns.VisitMapper visits, SimIns.FeeMapper fees, SimIns.SettleMapper settles, PlatformTransactionManager tm) {
        this.json = json; this.settings = settings; this.persons = persons; this.catalog = catalog;
        this.visits = visits; this.fees = fees; this.settles = settles;
        this.tx = new TransactionTemplate(tm);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override public ExtSystem system() { return ExtSystem.INSURANCE; }

    /** 业务拒绝：返回 infcode=-1。 */
    static final class Reject extends RuntimeException {
        Reject(String msg) { super(msg, null, false, false); }
    }

    @Override
    public String handle(String interfaceCode, String body) {
        JsonNode env;
        try { env = json.readTree(body); } catch (RuntimeException e) { return errorResponse(body, "-1", "报文格式错误"); }
        try {
            ObjectNode out = tx.execute(s -> dispatch(env));
            return ok(env, out);
        } catch (Reject r) {
            return errorResponse(body, "-1", r.getMessage());
        }
    }

    @Override
    public String errorResponse(String body, String code, String message) {
        ObjectNode r = json.createObjectNode().put("infcode", -1).put("inf_refmsgid", refMsgId())
                .put("refmsg_time", now()).put("respond_time", now()).put("err_msg", message);
        r.putNull("output");
        return json.writeValueAsString(r);
    }

    private String ok(JsonNode env, ObjectNode out) {
        ObjectNode r = json.createObjectNode().put("infcode", 0).put("inf_refmsgid", refMsgId())
                .put("refmsg_time", now()).put("respond_time", now());
        r.putNull("err_msg");
        r.set("output", out);
        return json.writeValueAsString(r);
    }

    private static String now() { return LocalDateTime.now().format(TIME); }
    private static String refMsgId() { return "SIMINS" + LocalDateTime.now().format(ID) + ThreadLocalRandom.current().nextInt(1000, 10000); }
    private static String newId(String prefix) { return prefix + LocalDateTime.now().format(ID) + ThreadLocalRandom.current().nextInt(100000, 1000000); }

    private ObjectNode dispatch(JsonNode env) {
        String infno = env.path("infno").asString("");
        for (String f : List.of("infno", "msgid", "fixmedins_code", "opter", "inf_time")) {
            if (env.path(f).asString("").isBlank()) throw new Reject("缺少必填字段：" + f);
        }
        String opterKey = env.path("opter").asString() + "|" + LocalDate.now();
        if (!"9001".equals(infno) && !Objects.equals(signs.get(opterKey), env.path("sign_no").asString(null)))
            throw new Reject("签到信息无效，请重新签到");
        JsonNode in = env.path("input");
        return switch (infno) {
            case "9001" -> signIn(opterKey);
            case "1101" -> person(in.path("data"));
            case "2201" -> register(in.path("data"));
            case "2202" -> cancelRegister(in.path("data"));
            case "2401" -> admit(in.path("mdtrtinfo"));
            case "2402" -> discharge(in.path("dscginfo"));
            case "2404" -> cancelAdmit(in.path("data"));
            case "2405" -> cancelDischarge(in.path("data"));
            case "2301" -> uploadFees(in.path("feedetail"));
            case "2302" -> cancelFees(in.path("data"));
            case "2303" -> settle(in.path("data"), false);
            case "2304" -> settle(in.path("data"), true);
            case "2305" -> cancelSettle(in.path("data"));
            case "2204" -> uploadFees(in.path("feedetail"));
            case "2205" -> cancelFees(in.path("data"));
            case "2206" -> settle(in.path("data"), false);
            case "2207" -> settle(in.path("data"), true);
            case "2208" -> cancelSettle(in.path("data"));
            case "5203" -> querySettle(in.path("data"));
            case "3201" -> reconcile(in.path("data"));
            default -> throw new Reject("不支持的交易编号：" + infno);
        };
    }

    // ------------------------------------------------------------------ 9001 / 1101

    private ObjectNode signIn(String opterKey) {
        String signNo = newId("SIGN");
        signs.put(opterKey, signNo);
        ObjectNode out = json.createObjectNode();
        out.set("signinoutb", json.createObjectNode().put("sign_time", now()).put("sign_no", signNo));
        return out;
    }

    private SimIns.Person findPerson(JsonNode d) {
        String type = d.path("mdtrt_cert_type").asString("");
        String no = d.path("mdtrt_cert_no").asString("").trim();
        var w = new LambdaQueryWrapper<SimIns.Person>();
        switch (type) {
            case "01" -> w.eq(SimIns.Person::getEcardNo, no);
            case "02" -> w.eq(SimIns.Person::getCertno, no.toUpperCase());
            case "03" -> w.eq(SimIns.Person::getCardSn, d.path("card_sn").asString(no));
            default -> throw new Reject("就诊凭证类型不正确：" + type);
        }
        SimIns.Person p = persons.selectOne(w);
        if (p == null) throw new Reject("未查询到该人员的参保信息");
        String name = d.path("psn_name").asString("");
        if (!name.isBlank() && !name.equals(p.getPsnName())) throw new Reject("人员姓名与证件信息不一致");
        return p;
    }

    private ObjectNode person(JsonNode d) {
        SimIns.Person p = findPerson(d);
        ObjectNode out = json.createObjectNode();
        out.set("baseinfo", json.createObjectNode().put("psn_no", p.getPsnNo()).put("psn_cert_type", "01").put("certno", p.getCertno())
                .put("psn_name", p.getPsnName()).put("gend", p.getGend()).put("naty", "01").put("brdy", p.getBrdy().toString())
                .put("age", Period.between(p.getBrdy(), LocalDate.now()).getYears()));
        ArrayNode insu = json.createArrayNode();
        insu.add(json.createObjectNode().put("balc", p.getAcctBalc()).put("insutype", p.getInsutype()).put("psn_type", p.getPsnType())
                .put("psn_insu_stas", p.getInsuStas()).put("psn_insu_date", "2020-01-01").put("cvlserv_flag", "0")
                .put("insuplc_admdvs", p.getInsuplcAdmdvs()).put("emp_name", p.getEmpName()));
        out.set("insuinfo", insu);
        out.set("idetinfo", json.createArrayNode());
        return out;
    }

    private SimIns.Person personByNo(String psnNo) {
        SimIns.Person p = persons.selectOne(new LambdaQueryWrapper<SimIns.Person>().eq(SimIns.Person::getPsnNo, psnNo));
        if (p == null) throw new Reject("人员编号不存在：" + psnNo);
        return p;
    }

    // ------------------------------------------------------------------ 2201 / 2202

    private ObjectNode register(JsonNode d) {
        SimIns.Person p = personByNo(d.path("psn_no").asString(""));
        if (!"1".equals(p.getInsuStas())) throw new Reject("参保状态异常（暂停参保），不能医保就诊");
        if (!p.getInsutype().equals(d.path("insutype").asString(""))) throw new Reject("险种类型与参保信息不符");
        String iptOtpNo = d.path("ipt_otp_no").asString("");
        if (iptOtpNo.isBlank()) throw new Reject("缺少门诊号");
        if (visits.exists(new LambdaQueryWrapper<SimIns.Visit>().eq(SimIns.Visit::getIptOtpNo, iptOtpNo).eq(SimIns.Visit::getStas, 1)))
            throw new Reject("门诊号已登记：" + iptOtpNo);
        SimIns.Visit v = new SimIns.Visit();
        v.setMdtrtId(newId("MD"));
        v.setPsnNo(p.getPsnNo());
        v.setInsutype(p.getInsutype());
        v.setIptOtpNo(iptOtpNo);
        v.setBegntime(LocalDateTime.parse(d.path("begntime").asString(now()), TIME));
        v.setStas(1);
        v.setMedType("11");
        visits.insert(v);
        ObjectNode out = json.createObjectNode();
        out.set("data", json.createObjectNode().put("mdtrt_id", v.getMdtrtId()).put("psn_no", v.getPsnNo()).put("ipt_otp_no", iptOtpNo));
        return out;
    }

    private SimIns.Visit activeVisit(String mdtrtId, String psnNo) {
        SimIns.Visit v = visits.selectOne(new LambdaQueryWrapper<SimIns.Visit>().eq(SimIns.Visit::getMdtrtId, mdtrtId));
        if (v == null || !v.getPsnNo().equals(psnNo)) throw new Reject("就诊信息不存在：" + mdtrtId);
        if (v.getStas() != 1) throw new Reject("就诊已撤销：" + mdtrtId);
        return v;
    }

    private ObjectNode cancelRegister(JsonNode d) {
        SimIns.Visit v = activeVisit(d.path("mdtrt_id").asString(""), d.path("psn_no").asString(""));
        if (fees.exists(new LambdaQueryWrapper<SimIns.Fee>().eq(SimIns.Fee::getMdtrtId, v.getMdtrtId()).eq(SimIns.Fee::getStas, 1).isNotNull(SimIns.Fee::getSetlId)))
            throw new Reject("该就诊已有结算，请先撤销结算");
        v.setStas(0);
        visits.updateById(v);
        for (SimIns.Fee f : fees.selectList(new LambdaQueryWrapper<SimIns.Fee>().eq(SimIns.Fee::getMdtrtId, v.getMdtrtId()).eq(SimIns.Fee::getStas, 1))) {
            f.setStas(0);
            fees.updateById(f);
        }
        return json.createObjectNode();
    }

    // ------------------------------------------------------------------ 2401 / 2402 / 2404 住院

    private ObjectNode admit(JsonNode d) {
        SimIns.Person p = personByNo(d.path("psn_no").asString(""));
        if (!"1".equals(p.getInsuStas())) throw new Reject("参保状态异常（暂停参保），不能医保住院");
        if (!p.getInsutype().equals(d.path("insutype").asString(""))) throw new Reject("险种类型与参保信息不符");
        String iptNo = d.path("ipt_no").asString("");
        if (iptNo.isBlank()) throw new Reject("缺少住院号");
        if (d.path("adm_diag_dscr").asString("").isBlank()) throw new Reject("缺少入院诊断");
        if (visits.exists(new LambdaQueryWrapper<SimIns.Visit>().eq(SimIns.Visit::getPsnNo, p.getPsnNo()).eq(SimIns.Visit::getMedType, "21")
                .eq(SimIns.Visit::getStas, 1).isNull(SimIns.Visit::getEndtime)))
            throw new Reject("该人员已有未出院的住院登记，不能重复办理入院");
        SimIns.Visit v = new SimIns.Visit();
        v.setMdtrtId(newId("MD"));
        v.setPsnNo(p.getPsnNo());
        v.setInsutype(p.getInsutype());
        v.setIptOtpNo(iptNo);
        v.setBegntime(LocalDateTime.parse(d.path("begntime").asString(now()), TIME));
        v.setStas(1);
        v.setMedType("21");
        visits.insert(v);
        ObjectNode out = json.createObjectNode();
        out.set("result", json.createObjectNode().put("mdtrt_id", v.getMdtrtId()).put("psn_no", v.getPsnNo()).put("ipt_otp_no", iptNo));
        return out;
    }

    private ObjectNode discharge(JsonNode d) {
        SimIns.Visit v = activeVisit(d.path("mdtrt_id").asString(""), d.path("psn_no").asString(""));
        if (!"21".equals(v.getMedType())) throw new Reject("不是住院就诊：" + v.getMdtrtId());
        v.setEndtime(LocalDateTime.parse(d.path("endtime").asString(now()), TIME));
        visits.updateById(v);
        return json.createObjectNode();
    }

    private ObjectNode cancelDischarge(JsonNode d) {
        SimIns.Visit v = activeVisit(d.path("mdtrt_id").asString(""), d.path("psn_no").asString(""));
        if (!"21".equals(v.getMedType())) throw new Reject("不是住院就诊：" + v.getMdtrtId());
        if (v.getEndtime() == null) throw new Reject("该住院尚未办理出院");
        if (settles.exists(new LambdaQueryWrapper<SimIns.Settle>().eq(SimIns.Settle::getMdtrtId, v.getMdtrtId()).eq(SimIns.Settle::getRefdSetlFlag, "0")))
            throw new Reject("该住院已结算，请先撤销结算");
        v.setEndtime(null);
        visits.updateById(v);
        return json.createObjectNode();
    }

    private ObjectNode cancelAdmit(JsonNode d) {
        SimIns.Visit v = activeVisit(d.path("mdtrt_id").asString(""), d.path("psn_no").asString(""));
        if (!"21".equals(v.getMedType())) throw new Reject("不是住院就诊：" + v.getMdtrtId());
        if (fees.exists(new LambdaQueryWrapper<SimIns.Fee>().eq(SimIns.Fee::getMdtrtId, v.getMdtrtId()).eq(SimIns.Fee::getStas, 1)))
            throw new Reject("该住院已上传费用，请先撤销费用明细");
        v.setStas(0);
        visits.updateById(v);
        return json.createObjectNode();
    }

    // ------------------------------------------------------------------ 2204 / 2205

    private ObjectNode uploadFees(JsonNode list) {
        if (!list.isArray() || list.isEmpty()) throw new Reject("费用明细不能为空");
        boolean strict = "ERROR".equals(settings.get(ExtSystem.INSURANCE, "unknownListPolicy"));
        ArrayNode result = json.createArrayNode();
        Set<String> seen = new HashSet<>();
        for (JsonNode d : list) {
            SimIns.Visit v = activeVisit(d.path("mdtrt_id").asString(""), d.path("psn_no").asString(""));
            String sn = d.path("feedetl_sn").asString("");
            if (sn.isBlank() || !seen.add(sn) || fees.exists(new LambdaQueryWrapper<SimIns.Fee>()
                    .eq(SimIns.Fee::getMdtrtId, v.getMdtrtId()).eq(SimIns.Fee::getFeedetlSn, sn).eq(SimIns.Fee::getStas, 1)))
                throw new Reject("费用明细流水号重复或为空：" + sn);
            BigDecimal cnt = decimal(d, "cnt"), pric = decimal(d, "pric"), amt = decimal(d, "det_item_fee_sumamt");
            if (cnt == null || pric == null || amt == null) throw new Reject("明细数量、单价、金额不能为空：" + sn);
            if (SettleCalc.r2(cnt.multiply(pric)).subtract(amt).abs().compareTo(new BigDecimal("0.01")) > 0)
                throw new Reject("明细金额与数量×单价不符：" + sn);
            String code = d.path("med_list_codg").asString("");
            SimIns.CatalogItem item = code.isBlank() ? null : catalog.selectOne(new LambdaQueryWrapper<SimIns.CatalogItem>().eq(SimIns.CatalogItem::getMedListCodg, code));
            if (item == null && strict) throw new Reject("医保目录中不存在该编码：" + code);
            String lv = item == null ? "03" : item.getChrgitmLv();
            SettleCalc.LineSplit sp = SettleCalc.split(new SettleCalc.Line(amt, cnt, pric, lv,
                    item == null ? BigDecimal.ONE : item.getSelfpayProp(), item == null ? null : item.getPricUplmtAmt()));
            SimIns.Fee f = new SimIns.Fee();
            f.setMdtrtId(v.getMdtrtId()); f.setPsnNo(v.getPsnNo()); f.setChrgBchno(d.path("chrg_bchno").asString(""));
            f.setFeedetlSn(sn); f.setMedListCodg(code); f.setMedinsListCodg(d.path("medins_list_codg").asString(null));
            f.setCnt(cnt); f.setPric(pric); f.setAmt(SettleCalc.r2(amt)); f.setChrgitmLv(lv);
            f.setSelfpayProp(item == null ? BigDecimal.ONE : item.getSelfpayProp()); f.setPricUplmtAmt(item == null ? null : item.getPricUplmtAmt());
            f.setFulamtOwnpay(sp.fulamtOwnpay()); f.setOverlmt(sp.overlmt()); f.setPreselfpay(sp.preselfpay()); f.setInscp(sp.inscp());
            f.setStas(1);
            fees.insert(f);
            result.add(json.createObjectNode().put("feedetl_sn", sn).put("det_item_fee_sumamt", f.getAmt()).put("cnt", cnt).put("pric", pric)
                    .put("pric_uplmt_amt", f.getPricUplmtAmt()).put("selfpay_prop", f.getSelfpayProp())
                    .put("fulamt_ownpay_amt", sp.fulamtOwnpay()).put("overlmt_amt", sp.overlmt()).put("preselfpay_amt", sp.preselfpay())
                    .put("inscp_scp_amt", sp.inscp()).put("chrgitm_lv", lv).put("med_chrgitm_type", item == null ? null : item.getListType())
                    .put("memo", item == null ? "目录外项目，按自费处理" : null));
        }
        ObjectNode out = json.createObjectNode();
        out.set("result", result);
        return out;
    }

    private List<SimIns.Fee> unsettled(String mdtrtId, String chrgBchno) {
        return fees.selectList(new LambdaQueryWrapper<SimIns.Fee>().eq(SimIns.Fee::getMdtrtId, mdtrtId).eq(SimIns.Fee::getStas, 1)
                .isNull(SimIns.Fee::getSetlId).eq(chrgBchno != null && !chrgBchno.isBlank(), SimIns.Fee::getChrgBchno, chrgBchno)
                .orderByAsc(SimIns.Fee::getId));
    }

    private ObjectNode cancelFees(JsonNode d) {
        SimIns.Visit v = activeVisit(d.path("mdtrt_id").asString(""), d.path("psn_no").asString(""));
        String bch = d.path("chrg_bchno").asString(null);
        if (fees.exists(new LambdaQueryWrapper<SimIns.Fee>().eq(SimIns.Fee::getMdtrtId, v.getMdtrtId()).eq(SimIns.Fee::getStas, 1)
                .isNotNull(SimIns.Fee::getSetlId).eq(bch != null && !bch.isBlank(), SimIns.Fee::getChrgBchno, bch)))
            throw new Reject("费用已结算，请先撤销结算");
        for (SimIns.Fee f : unsettled(v.getMdtrtId(), bch)) { f.setStas(0); fees.updateById(f); }
        return json.createObjectNode();
    }

    // ------------------------------------------------------------------ 2206 / 2207 / 2208 / 5203

    private SettleCalc.Params params(String insutype) {
        String t = "390".equals(insutype) ? "390" : "310";
        return new SettleCalc.Params(settings.decimal(ExtSystem.INSURANCE, "dedc" + t), settings.decimal(ExtSystem.INSURANCE, "ratio" + t),
                settings.decimal(ExtSystem.INSURANCE, "cap" + t));
    }

    /** 年度累计跨年清零。 */
    private void rollYear(SimIns.Person p) {
        int y = LocalDate.now().getYear();
        if (p.getAccYear() == null || p.getAccYear() != y) { p.setAccYear(y); p.setAccDedc(ZERO); p.setAccPool(ZERO); }
    }

    private ObjectNode settle(JsonNode d, boolean commit) {
        SimIns.Visit v = activeVisit(d.path("mdtrt_id").asString(""), d.path("psn_no").asString(""));
        SimIns.Person p = personByNo(v.getPsnNo());
        if (!"1".equals(p.getInsuStas())) throw new Reject("参保状态异常（暂停参保），不能结算");
        if (commit && "21".equals(v.getMedType()) && v.getEndtime() == null) throw new Reject("住院结算前须办理出院（2402）");
        if ("21".equals(v.getMedType()) != "21".equals(d.path("med_type").asString(""))) throw new Reject("医疗类别与就诊类型不符");
        String bch = d.path("chrg_bchno").asString("");
        List<SimIns.Fee> list = unsettled(v.getMdtrtId(), bch);
        if (list.isEmpty()) {
            if (fees.exists(new LambdaQueryWrapper<SimIns.Fee>().eq(SimIns.Fee::getMdtrtId, v.getMdtrtId()).eq(SimIns.Fee::getChrgBchno, bch)
                    .eq(SimIns.Fee::getStas, 1).isNotNull(SimIns.Fee::getSetlId)))
                throw new Reject("该收费批次已结算，请用结算信息查询（5203）获取结果");
            throw new Reject("没有待结算的费用明细");
        }
        BigDecimal total = list.stream().map(SimIns.Fee::getAmt).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal declared = decimal(d, "medfee_sumamt");
        if (declared == null || declared.compareTo(total) != 0) throw new Reject("医疗费总额与上传明细合计不一致（明细合计 " + total + "）");
        rollYear(p);
        boolean acct = "1".equals(d.path("acct_used_flag").asString("0")) && "310".equals(p.getInsutype());
        SettleCalc.Result r = SettleCalc.settle(
                list.stream().map(f -> new SettleCalc.LineSplit(f.getFulamtOwnpay(), f.getOverlmt(), f.getPreselfpay(), f.getInscp())).toList(),
                list.stream().map(SimIns.Fee::getAmt).toList(), params(v.getInsutype()),
                new SettleCalc.State(p.getAccDedc(), p.getAccPool(), p.getAcctBalc()), acct);
        SimIns.Settle s = new SimIns.Settle();
        s.setMdtrtId(v.getMdtrtId()); s.setPsnNo(p.getPsnNo()); s.setInsutype(v.getInsutype()); s.setChrgBchno(bch);
        s.setMedfeeSumamt(r.medfee()); s.setFulamtOwnpayAmt(r.fulamtOwnpay()); s.setOverlmtSelfpay(r.overlmt()); s.setPreselfpayAmt(r.preselfpay());
        s.setInscpScpAmt(r.inscp()); s.setActPayDedc(r.dedc()); s.setHifpPay(r.hifp()); s.setPoolPropSelfpay(r.poolPropSelfpay());
        s.setFundPaySumamt(r.fund()); s.setPsnPartAmt(r.psnPart()); s.setAcctPay(r.acct()); s.setPsnCashPay(r.cash());
        s.setBalc(p.getAcctBalc().subtract(r.acct())); s.setSetlTime(LocalDateTime.now()); s.setRefdSetlFlag("0");
        if (commit) {
            s.setSetlId(newId("ST"));
            settles.insert(s);
            for (SimIns.Fee f : list) { f.setSetlId(s.getSetlId()); fees.updateById(f); }
            p.setAccDedc(p.getAccDedc().add(r.dedc()));
            p.setAccPool(p.getAccPool().add(r.hifp()));
            p.setAcctBalc(s.getBalc());
            persons.updateById(p);
        }
        return setlOutput(s);
    }

    private ObjectNode setlOutput(SimIns.Settle s) {
        ObjectNode out = json.createObjectNode();
        out.set("setlinfo", json.createObjectNode().put("setl_id", s.getSetlId()).put("mdtrt_id", s.getMdtrtId()).put("psn_no", s.getPsnNo())
                .put("insutype", s.getInsutype()).put("medfee_sumamt", s.getMedfeeSumamt()).put("fulamt_ownpay_amt", s.getFulamtOwnpayAmt())
                .put("overlmt_selfpay", s.getOverlmtSelfpay()).put("preselfpay_amt", s.getPreselfpayAmt()).put("inscp_scp_amt", s.getInscpScpAmt())
                .put("act_pay_dedc", s.getActPayDedc()).put("hifp_pay", s.getHifpPay()).put("pool_prop_selfpay", s.getPoolPropSelfpay())
                .put("cvlserv_pay", ZERO).put("hifes_pay", ZERO).put("hifmi_pay", ZERO).put("hifob_pay", ZERO).put("maf_pay", ZERO)
                .put("oth_pay", ZERO).put("fund_pay_sumamt", s.getFundPaySumamt()).put("psn_part_amt", s.getPsnPartAmt())
                .put("acct_pay", s.getAcctPay()).put("psn_cash_pay", s.getPsnCashPay()).put("balc", s.getBalc())
                .put("acct_mulaid_pay", ZERO).put("setl_time", s.getSetlTime().format(TIME)).put("refd_setl_flag", s.getRefdSetlFlag()));
        out.set("setldetail", json.createArrayNode());
        return out;
    }

    private ObjectNode cancelSettle(JsonNode d) {
        String setlId = d.path("setl_id").asString("");
        SimIns.Settle s = settles.selectOne(new LambdaQueryWrapper<SimIns.Settle>().eq(SimIns.Settle::getSetlId, setlId));
        if (s == null || !s.getPsnNo().equals(d.path("psn_no").asString("")) || !s.getMdtrtId().equals(d.path("mdtrt_id").asString("")))
            throw new Reject("结算信息不存在：" + setlId);
        if (!"0".equals(s.getRefdSetlFlag())) throw new Reject("该结算已撤销或为冲销记录：" + setlId);
        SimIns.Person p = personByNo(s.getPsnNo());
        rollYear(p);
        SimIns.Settle rev = new SimIns.Settle();
        rev.setSetlId(newId("ST")); rev.setMdtrtId(s.getMdtrtId()); rev.setPsnNo(s.getPsnNo()); rev.setInsutype(s.getInsutype());
        rev.setChrgBchno(s.getChrgBchno()); rev.setMedfeeSumamt(s.getMedfeeSumamt().negate()); rev.setFulamtOwnpayAmt(s.getFulamtOwnpayAmt().negate());
        rev.setOverlmtSelfpay(s.getOverlmtSelfpay().negate()); rev.setPreselfpayAmt(s.getPreselfpayAmt().negate());
        rev.setInscpScpAmt(s.getInscpScpAmt().negate()); rev.setActPayDedc(s.getActPayDedc().negate()); rev.setHifpPay(s.getHifpPay().negate());
        rev.setPoolPropSelfpay(s.getPoolPropSelfpay().negate()); rev.setFundPaySumamt(s.getFundPaySumamt().negate());
        rev.setPsnPartAmt(s.getPsnPartAmt().negate()); rev.setAcctPay(s.getAcctPay().negate()); rev.setPsnCashPay(s.getPsnCashPay().negate());
        rev.setBalc(p.getAcctBalc().add(s.getAcctPay())); rev.setSetlTime(LocalDateTime.now()); rev.setRefdSetlFlag("2"); rev.setOrigSetlId(setlId);
        settles.insert(rev);
        s.setRefdSetlFlag("1");
        settles.updateById(s);
        // 撤销结算后明细回到"已上传未结算"，可再次结算或用 2205 撤销
        for (SimIns.Fee f : fees.selectList(new LambdaQueryWrapper<SimIns.Fee>().eq(SimIns.Fee::getSetlId, setlId))) {
            f.setSetlId(null);
            fees.updateById(f);
        }
        if (p.getAccYear() != null && s.getSetlTime().getYear() == p.getAccYear()) {
            p.setAccDedc(p.getAccDedc().subtract(s.getActPayDedc()).max(ZERO));
            p.setAccPool(p.getAccPool().subtract(s.getHifpPay()).max(ZERO));
        }
        p.setAcctBalc(rev.getBalc());
        persons.updateById(p);
        return setlOutput(rev);
    }

    private ObjectNode querySettle(JsonNode d) {
        String setlId = d.path("setl_id").asString("");
        var w = new LambdaQueryWrapper<SimIns.Settle>().eq(SimIns.Settle::getPsnNo, d.path("psn_no").asString(""));
        if (!setlId.isBlank()) w.eq(SimIns.Settle::getSetlId, setlId);
        else w.eq(SimIns.Settle::getMdtrtId, d.path("mdtrt_id").asString("")).eq(SimIns.Settle::getRefdSetlFlag, "0");
        List<SimIns.Settle> l = settles.selectList(w.orderByDesc(SimIns.Settle::getId));
        if (l.isEmpty()) {
            ObjectNode out = json.createObjectNode();
            out.putNull("setlinfo");
            return out;
        }
        return setlOutput(l.getFirst());
    }

    // ------------------------------------------------------------------ 3201

    private ObjectNode reconcile(JsonNode d) {
        LocalDate b = LocalDate.parse(d.path("stmt_begndate").asString()), e = LocalDate.parse(d.path("stmt_enddate").asString());
        String insutype = d.path("insutype").asString("");
        List<SimIns.Settle> l = settles.selectList(new LambdaQueryWrapper<SimIns.Settle>()
                .eq(!insutype.isBlank(), SimIns.Settle::getInsutype, insutype)
                .ge(SimIns.Settle::getSetlTime, b.atStartOfDay()).lt(SimIns.Settle::getSetlTime, e.plusDays(1).atStartOfDay()));
        BigDecimal med = BigDecimal.ZERO, fund = BigDecimal.ZERO, acct = BigDecimal.ZERO;
        int cnt = 0;
        for (SimIns.Settle s : l) {
            med = med.add(s.getMedfeeSumamt()); fund = fund.add(s.getFundPaySumamt()); acct = acct.add(s.getAcctPay());
            cnt += "2".equals(s.getRefdSetlFlag()) ? -1 : 1;
        }
        boolean okMed = med.compareTo(decimalOr0(d, "medfee_sumamt")) == 0, okFund = fund.compareTo(decimalOr0(d, "fund_pay_sumamt")) == 0;
        boolean okAcct = acct.compareTo(decimalOr0(d, "acct_pay")) == 0, okCnt = cnt == d.path("fixmedins_setl_cnt").asInt(-1);
        boolean ok = okMed && okFund && okAcct && okCnt;
        String dscr = ok ? "对账一致" : String.format("医保端：医疗费总额 %s，基金支付 %s，个人账户 %s，结算笔数 %d", SettleCalc.r2(med), SettleCalc.r2(fund), SettleCalc.r2(acct), cnt);
        ObjectNode out = json.createObjectNode();
        out.set("stmtinfo", json.createObjectNode().put("setl_optins", d.path("setl_optins").asString(null))
                .put("stmt_rslt", ok ? "0" : "1").put("stmt_rslt_dscr", dscr));
        return out;
    }

    private static BigDecimal decimal(JsonNode n, String k) {
        if (!n.hasNonNull(k)) return null;
        try { return new BigDecimal(n.get(k).asString()); } catch (NumberFormatException e) { throw new Reject("数值格式错误：" + k); }
    }

    private static BigDecimal decimalOr0(JsonNode n, String k) { BigDecimal v = decimal(n, k); return v == null ? BigDecimal.ZERO : v; }
}

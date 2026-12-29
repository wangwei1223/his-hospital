package com.his.ext.insurance;

import com.his.ext.ExtCallException;
import com.his.ext.ExtInvoker;
import com.his.ext.ExtProperties;
import com.his.ext.ExtSystem;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 医保客户端：按《国家医疗保障信息平台 定点医药机构接口规范》组装报文（infno / msgid / input → infcode / output）。
 * 每个操作员每天首次调用前自动签到（9001），签到失效时重新签到并重试一次。
 * 业务模块（挂号、收费、住院）只调用这里的方法，不直接接触报文。
 */
@Component
public class InsuranceClient {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter MSG = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private final ExtInvoker invoker;
    private final ExtProperties props;
    private final JsonMapper json;
    private final AtomicInteger seq = new AtomicInteger();
    private final Map<String, String> signNos = new ConcurrentHashMap<>();

    public InsuranceClient(ExtInvoker invoker, ExtProperties props, JsonMapper json) {
        this.invoker = invoker; this.props = props; this.json = json;
    }

    // ------------------------------------------------------------------ 类型

    /** @param certType 就诊凭证类型：01 医保电子凭证 / 02 居民身份证 / 03 社会保障卡 */
    public record PersonQuery(String certType, String certNo, String cardSn, String psnName) {}
    public record Insu(String insutype, String psnType, BigDecimal balc, String psnInsuStas, String insuplcAdmdvs, String empName) {}
    public record PersonInfo(String psnNo, String psnName, String gend, LocalDate brdy, Integer age, String certno, List<Insu> insuinfo) {}

    public record OtpRegister(String psnNo, String insutype, String mdtrtCertType, String mdtrtCertNo, String iptOtpNo,
                              String atddrNo, String drName, String deptCode, String deptName, LocalDateTime begntime) {}
    public record RegisterResult(String mdtrtId, String psnNo, String iptOtpNo) {}

    /** 2401 入院办理。iptNo 为住院号，diagCode / diagName 为入院诊断。 */
    public record IptAdmit(String psnNo, String insutype, String mdtrtCertType, String mdtrtCertNo, String iptNo, String medrcdno,
                           String atddrNo, String drName, String deptCode, String deptName, String bedNo, String diagCode,
                           String diagName, LocalDateTime begntime) {}

    public record FeeDetail(String feedetlSn, String medListCodg, String medinsListCodg, BigDecimal cnt, BigDecimal pric,
                            BigDecimal detItemFeeSumamt, String bilgDeptCodg, String bilgDrCodg, LocalDateTime feeOcurTime) {}
    public record FeeResult(String feedetlSn, BigDecimal detItemFeeSumamt, BigDecimal pricUplmtAmt, BigDecimal selfpayProp,
                            BigDecimal fulamtOwnpayAmt, BigDecimal overlmtAmt, BigDecimal preselfpayAmt, BigDecimal inscpScpAmt,
                            String chrgitmLv) {}

    /** @param acctUsedFlag 是否使用个人账户 */
    public record SettleRequest(String psnNo, String mdtrtId, String chrgBchno, String mdtrtCertType, String mdtrtCertNo,
                                String insutype, BigDecimal medfeeSumamt, boolean acctUsedFlag) {}
    /**
     * 结算结果。medfee 总费用 = fund 基金支付 + psnPart 个人负担；psnPart = acctPay 个人账户 + psnCashPay 现金。
     * 院内以医保返回金额为准。
     */
    public record SettleResult(String setlId, String mdtrtId, String psnNo, BigDecimal medfeeSumamt, BigDecimal fulamtOwnpayAmt,
                               BigDecimal overlmtSelfpay, BigDecimal preselfpayAmt, BigDecimal inscpScpAmt, BigDecimal actPayDedc,
                               BigDecimal hifpPay, BigDecimal poolPropSelfpay, BigDecimal fundPaySumamt, BigDecimal psnPartAmt,
                               BigDecimal acctPay, BigDecimal psnCashPay, BigDecimal balc, LocalDateTime setlTime, String refdSetlFlag) {}

    public record ReconRequest(String insutype, String clrType, LocalDate begndate, LocalDate enddate,
                               BigDecimal medfeeSumamt, BigDecimal fundPaySumamt, BigDecimal acctPay, int fixmedinsSetlCnt) {}
    /** @param stmtRslt 0 对平 / 1 不平 */
    public record ReconResult(String stmtRslt, String stmtRsltDscr) {}

    // ------------------------------------------------------------------ 接口

    /** 1101 人员信息获取。 */
    public PersonInfo queryPerson(PersonQuery q, String bizKey) {
        ObjectNode data = json.createObjectNode()
                .put("mdtrt_cert_type", q.certType()).put("mdtrt_cert_no", q.certNo())
                .put("card_sn", q.cardSn()).put("begntime", LocalDateTime.now().format(TIME))
                .put("psn_cert_type", "01").put("certno", "02".equals(q.certType()) ? q.certNo() : null).put("psn_name", q.psnName());
        JsonNode out = call("1101", wrap("data", data), "PERSON", bizKey);
        JsonNode b = out.path("baseinfo");
        List<Insu> insu = new ArrayList<>();
        for (JsonNode i : out.path("insuinfo")) {
            insu.add(new Insu(str(i, "insutype"), str(i, "psn_type"), dec(i, "balc"), str(i, "psn_insu_stas"),
                    str(i, "insuplc_admdvs"), str(i, "emp_name")));
        }
        return new PersonInfo(str(b, "psn_no"), str(b, "psn_name"), str(b, "gend"),
                b.hasNonNull("brdy") ? LocalDate.parse(b.get("brdy").asString()) : null,
                b.hasNonNull("age") ? b.get("age").asInt() : null, str(b, "certno"), insu);
    }

    /** 2201 门诊挂号。 */
    public RegisterResult register(OtpRegister r) {
        ObjectNode data = json.createObjectNode()
                .put("psn_no", r.psnNo()).put("insutype", r.insutype()).put("begntime", r.begntime().format(TIME))
                .put("mdtrt_cert_type", r.mdtrtCertType()).put("mdtrt_cert_no", r.mdtrtCertNo())
                .put("ipt_otp_no", r.iptOtpNo()).put("atddr_no", r.atddrNo()).put("dr_name", r.drName())
                .put("dept_code", r.deptCode()).put("dept_name", r.deptName()).put("caty", r.deptCode());
        JsonNode d = call("2201", wrap("data", data), "OTP_REGISTER", r.iptOtpNo()).path("data");
        return new RegisterResult(str(d, "mdtrt_id"), str(d, "psn_no"), str(d, "ipt_otp_no"));
    }

    /** 2202 门诊挂号撤销。 */
    public void cancelRegister(String psnNo, String mdtrtId, String iptOtpNo) {
        call("2202", wrap("data", json.createObjectNode().put("psn_no", psnNo).put("mdtrt_id", mdtrtId).put("ipt_otp_no", iptOtpNo)),
                "OTP_REGISTER_CANCEL", mdtrtId);
    }

    /** 2401 入院办理：返回住院就诊 ID（mdtrt_id），之后住院费用上传、结算都用它。 */
    public RegisterResult admit(IptAdmit a) {
        ObjectNode info = json.createObjectNode()
                .put("psn_no", a.psnNo()).put("insutype", a.insutype()).put("begntime", a.begntime().format(TIME))
                .put("mdtrt_cert_type", a.mdtrtCertType()).put("mdtrt_cert_no", a.mdtrtCertNo()).put("med_type", "21")
                .put("ipt_no", a.iptNo()).put("medrcdno", a.medrcdno()).put("atddr_no", a.atddrNo()).put("chfpdr_name", a.drName())
                .put("adm_diag_dscr", a.diagName()).put("adm_dept_codg", a.deptCode()).put("adm_dept_name", a.deptName())
                .put("adm_bed", a.bedNo()).put("dscg_maindiag_code", a.diagCode()).put("dscg_maindiag_name", a.diagName());
        ArrayNode dise = json.createArrayNode();
        dise.add(json.createObjectNode().put("psn_no", a.psnNo()).put("diag_type", "1").put("maindiag_flag", "1")
                .put("diag_srt_no", "1").put("diag_code", a.diagCode()).put("diag_name", a.diagName())
                .put("diag_dept", a.deptName()).put("dise_dor_no", a.atddrNo()).put("dise_dor_name", a.drName())
                .put("diag_time", a.begntime().format(TIME)));
        ObjectNode input = json.createObjectNode();
        input.set("mdtrtinfo", info);
        input.set("diseinfo", dise);
        JsonNode d = call("2401", input, "IPT_ADMIT", a.iptNo()).path("result");
        return new RegisterResult(str(d, "mdtrt_id"), str(d, "psn_no"), str(d, "ipt_otp_no"));
    }

    /** 2404 入院办理撤销（未上传费用、未结算时）。 */
    public void cancelAdmit(String psnNo, String mdtrtId) {
        call("2404", wrap("data", json.createObjectNode().put("psn_no", psnNo).put("mdtrt_id", mdtrtId)), "IPT_ADMIT_CANCEL", mdtrtId);
    }

    /** 2402 出院办理。 */
    public void discharge(String psnNo, String mdtrtId, String insutype, LocalDateTime endtime, String diagCode, String diagName,
                          String deptCode, String deptName, String dscgWay) {
        ObjectNode info = json.createObjectNode().put("mdtrt_id", mdtrtId).put("psn_no", psnNo).put("insutype", insutype)
                .put("endtime", endtime.format(TIME)).put("dscg_dept_codg", deptCode).put("dscg_dept_name", deptName)
                .put("dscg_way", dscgWay == null ? "1" : dscgWay).put("dscg_maindiag_code", diagCode).put("dscg_maindiag_name", diagName);
        ObjectNode input = json.createObjectNode();
        input.set("dscginfo", info);
        call("2402", input, "IPT_DISCHARGE", mdtrtId);
    }

    /** 2405 出院办理撤销（未结算时，撤销出院核对用）。 */
    public void cancelDischarge(String psnNo, String mdtrtId) {
        call("2405", wrap("data", json.createObjectNode().put("psn_no", psnNo).put("mdtrt_id", mdtrtId)), "IPT_DISCHARGE_CANCEL", mdtrtId);
    }

    /** 2301 住院费用明细上传。 */
    public List<FeeResult> uploadIptFees(String mdtrtId, String psnNo, String chrgBchno, List<FeeDetail> details) {
        return feeUpload("2301", "IPT_FEE_UPLOAD", mdtrtId, psnNo, chrgBchno, details);
    }

    /** 2302 住院费用明细撤销（chrgBchno 为空撤销该住院全部未结算明细）。 */
    public void cancelIptFees(String mdtrtId, String psnNo, String chrgBchno) {
        call("2302", wrap("data", json.createObjectNode().put("mdtrt_id", mdtrtId).put("psn_no", psnNo).put("chrg_bchno", chrgBchno)),
                "IPT_FEE_CANCEL", chrgBchno == null ? mdtrtId : chrgBchno);
    }

    /** 2303 住院预结算。 */
    public SettleResult iptPreSettle(SettleRequest r) { return settleCall("2303", r, "IPT_PRESETTLE", "21"); }

    /** 2304 住院结算（须已办理出院 2402）。超时须用 {@link #querySettlement} 确认。 */
    public SettleResult iptSettle(SettleRequest r) { return settleCall("2304", r, "IPT_SETTLE", "21"); }

    /** 2305 住院结算撤销。 */
    public SettleResult iptCancelSettle(String psnNo, String mdtrtId, String setlId) {
        JsonNode out = call("2305", wrap("data", json.createObjectNode().put("psn_no", psnNo).put("mdtrt_id", mdtrtId).put("setl_id", setlId)),
                "IPT_SETTLE_CANCEL", setlId);
        return settleResult(out.path("setlinfo"));
    }

    /** 2204 门诊费用明细上传。返回医保对每条明细的分割结果。 */
    public List<FeeResult> uploadFees(String mdtrtId, String psnNo, String chrgBchno, List<FeeDetail> details) {
        return feeUpload("2204", "OTP_FEE_UPLOAD", mdtrtId, psnNo, chrgBchno, details);
    }

    private List<FeeResult> feeUpload(String infno, String bizType, String mdtrtId, String psnNo, String chrgBchno, List<FeeDetail> details) {
        ArrayNode arr = json.createArrayNode();
        for (FeeDetail f : details) {
            arr.add(json.createObjectNode()
                    .put("feedetl_sn", f.feedetlSn()).put("mdtrt_id", mdtrtId).put("psn_no", psnNo).put("chrg_bchno", chrgBchno)
                    .put("fee_ocur_time", f.feeOcurTime() == null ? LocalDateTime.now().format(TIME) : f.feeOcurTime().format(TIME))
                    .put("med_list_codg", f.medListCodg()).put("medins_list_codg", f.medinsListCodg())
                    .put("det_item_fee_sumamt", f.detItemFeeSumamt()).put("cnt", f.cnt()).put("pric", f.pric())
                    .put("bilg_dept_codg", f.bilgDeptCodg()).put("bilg_dr_codg", f.bilgDrCodg()));
        }
        ObjectNode input = json.createObjectNode();
        input.set("feedetail", arr);
        List<FeeResult> out = new ArrayList<>();
        for (JsonNode r : call(infno, input, bizType, chrgBchno).path("result")) {
            out.add(new FeeResult(str(r, "feedetl_sn"), dec(r, "det_item_fee_sumamt"), dec(r, "pric_uplmt_amt"), dec(r, "selfpay_prop"),
                    dec(r, "fulamt_ownpay_amt"), dec(r, "overlmt_amt"), dec(r, "preselfpay_amt"), dec(r, "inscp_scp_amt"), str(r, "chrgitm_lv")));
        }
        return out;
    }

    /** 2205 门诊费用明细撤销（chrgBchno 为空撤销该就诊全部未结算明细）。 */
    public void cancelFees(String mdtrtId, String psnNo, String chrgBchno) {
        call("2205", wrap("data", json.createObjectNode().put("mdtrt_id", mdtrtId).put("psn_no", psnNo).put("chrg_bchno", chrgBchno)),
                "OTP_FEE_CANCEL", chrgBchno == null ? mdtrtId : chrgBchno);
    }

    /** 2206 门诊预结算（不扣费，用于告知患者自付金额）。 */
    public SettleResult preSettle(SettleRequest r) { return settleCall("2206", r, "OTP_PRESETTLE", "11"); }

    /** 2207 门诊结算。超时须用 {@link #querySettlement} 确认是否已结算。 */
    public SettleResult settle(SettleRequest r) { return settleCall("2207", r, "OTP_SETTLE", "11"); }

    /** 2208 门诊结算撤销，返回冲销结算信息。 */
    public SettleResult cancelSettle(String psnNo, String mdtrtId, String setlId) {
        JsonNode out = call("2208", wrap("data", json.createObjectNode().put("psn_no", psnNo).put("mdtrt_id", mdtrtId).put("setl_id", setlId)),
                "OTP_SETTLE_CANCEL", setlId);
        return settleResult(out.path("setlinfo"));
    }

    /** 5203 结算信息查询：确认超时后的结算结果。未结算返回 null。 */
    public SettleResult querySettlement(String psnNo, String mdtrtId, String setlId) {
        JsonNode out = call("5203", wrap("data", json.createObjectNode().put("psn_no", psnNo).put("mdtrt_id", mdtrtId).put("setl_id", setlId)),
                "SETTLE_QUERY", setlId == null ? mdtrtId : setlId);
        JsonNode s = out.path("setlinfo");
        return s.isMissingNode() || s.isNull() || !s.hasNonNull("setl_id") ? null : settleResult(s);
    }

    /** 3201 医药机构费用结算对总账。 */
    public ReconResult reconcileTotal(ReconRequest r) {
        ObjectNode data = json.createObjectNode()
                .put("insutype", r.insutype()).put("clr_type", r.clrType()).put("setl_optins", props.insurance().mdtrtAreaAdmvs())
                .put("stmt_begndate", r.begndate().toString()).put("stmt_enddate", r.enddate().toString())
                .put("medfee_sumamt", r.medfeeSumamt()).put("fund_pay_sumamt", r.fundPaySumamt()).put("acct_pay", r.acctPay())
                .put("fixmedins_setl_cnt", r.fixmedinsSetlCnt());
        JsonNode s = call("3201", wrap("data", data), "RECON_TOTAL", r.begndate() + "~" + r.enddate()).path("stmtinfo");
        return new ReconResult(str(s, "stmt_rslt"), str(s, "stmt_rslt_dscr"));
    }

    // ------------------------------------------------------------------ 报文

    private SettleResult settleCall(String infno, SettleRequest r, String bizType, String medType) {
        ObjectNode data = json.createObjectNode()
                .put("psn_no", r.psnNo()).put("mdtrt_cert_type", r.mdtrtCertType()).put("mdtrt_cert_no", r.mdtrtCertNo())
                .put("med_type", medType).put("medfee_sumamt", r.medfeeSumamt()).put("psn_setlway", "01")
                .put("mdtrt_id", r.mdtrtId()).put("chrg_bchno", r.chrgBchno()).put("insutype", r.insutype())
                .put("acct_used_flag", r.acctUsedFlag() ? "1" : "0");
        return settleResult(call(infno, wrap("data", data), bizType, r.chrgBchno()).path("setlinfo"));
    }

    private SettleResult settleResult(JsonNode s) {
        return new SettleResult(str(s, "setl_id"), str(s, "mdtrt_id"), str(s, "psn_no"), dec(s, "medfee_sumamt"),
                dec(s, "fulamt_ownpay_amt"), dec(s, "overlmt_selfpay"), dec(s, "preselfpay_amt"), dec(s, "inscp_scp_amt"),
                dec(s, "act_pay_dedc"), dec(s, "hifp_pay"), dec(s, "pool_prop_selfpay"), dec(s, "fund_pay_sumamt"),
                dec(s, "psn_part_amt"), dec(s, "acct_pay"), dec(s, "psn_cash_pay"), dec(s, "balc"),
                s.hasNonNull("setl_time") ? LocalDateTime.parse(s.get("setl_time").asString(), TIME) : null, str(s, "refd_setl_flag"));
    }

    private ObjectNode wrap(String key, ObjectNode data) {
        ObjectNode input = json.createObjectNode();
        input.set(key, data);
        return input;
    }

    private JsonNode call(String infno, ObjectNode input, String bizType, String bizKey) {
        SessionUser u = CurrentUser.getOrNull();
        String opter = u == null ? "SYSTEM" : u.username();
        String opterName = u == null ? "系统" : u.displayName();
        try {
            return send(infno, input, bizType, bizKey, opter, opterName, signNo(opter, opterName));
        } catch (ExtCallException e) {
            // 签到失效（如医保端重启或跨日）：重新签到后重试一次
            if (e.isUncertain() || e.getErrMsg() == null || !e.getErrMsg().contains("签到")) throw e;
            signNos.remove(opter + "|" + LocalDate.now());
            return send(infno, input, bizType, bizKey, opter, opterName, signNo(opter, opterName));
        }
    }

    private String signNo(String opter, String opterName) {
        return signNos.computeIfAbsent(opter + "|" + LocalDate.now(), k -> {
            ObjectNode in = json.createObjectNode();
            in.set("signIn", json.createObjectNode().put("opter_no", opter).put("mac", "00-00-00-00-00-00").put("ip", "127.0.0.1"));
            return send("9001", in, "SIGN_IN", opter, opter, opterName, "").path("signinoutb").path("sign_no").asString();
        });
    }

    private JsonNode send(String infno, ObjectNode input, String bizType, String bizKey, String opter, String opterName, String signNo) {
        ExtProperties.Insurance cfg = props.insurance();
        LocalDateTime now = LocalDateTime.now();
        String msgId = cfg.fixmedinsCode() + now.format(MSG) + String.format("%04d", Math.floorMod(seq.incrementAndGet(), 10000));
        ObjectNode env = json.createObjectNode()
                .put("infno", infno).put("msgid", msgId).put("mdtrt_area_admvs", cfg.mdtrtAreaAdmvs())
                .put("insuplc_admdvs", cfg.mdtrtAreaAdmvs()).put("recer_sys_code", "HIS").put("dev_no", "").put("dev_safe_info", "")
                .put("cainfo", "").put("signtype", "SM2").put("infver", cfg.infver()).put("opter_type", "1")
                .put("opter", opter).put("opter_name", opterName).put("inf_time", now.format(TIME))
                .put("fixmedins_code", cfg.fixmedinsCode()).put("fixmedins_name", cfg.fixmedinsName()).put("sign_no", signNo);
        env.set("input", input);
        String resp = invoker.call(new ExtInvoker.Call(ExtSystem.INSURANCE, infno, bizType, bizKey, msgId), json.writeValueAsString(env), body -> {
            JsonNode r = json.readTree(body);
            int code = r.path("infcode").asInt(-1);
            return code == 0 ? ExtInvoker.Verdict.success() : new ExtInvoker.Verdict(false, String.valueOf(code), r.path("err_msg").asString());
        });
        return json.readTree(resp).path("output");
    }

    private static String str(JsonNode n, String k) { return n.hasNonNull(k) ? n.get(k).asString() : null; }
    private static BigDecimal dec(JsonNode n, String k) { return n.hasNonNull(k) ? new BigDecimal(n.get(k).asString()) : null; }
}

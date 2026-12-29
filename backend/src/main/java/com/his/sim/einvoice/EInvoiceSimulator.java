package com.his.sim.einvoice;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.ext.ExtProperties;
import com.his.ext.ExtSigner;
import com.his.ext.ExtSystem;
import com.his.sim.Simulator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 数电发票模拟服务：开具蓝票（20 位发票号码）、全额红冲（生成红字发票、蓝票状态改为已红冲）、查询。
 * 校验：明细金额 = 数量×单价、合计 = 明细之和、单位购买方须有税号；同一请求流水号重复提交返回原发票。
 */
@Component
public class EInvoiceSimulator implements Simulator {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final JsonMapper json;
    private final ExtSigner signer;
    private final ExtProperties props;
    private final SimEInvoice.SimEInvoiceMapper mapper;
    private final TransactionTemplate tx;

    public EInvoiceSimulator(JsonMapper json, ExtSigner signer, ExtProperties props, SimEInvoice.SimEInvoiceMapper mapper, PlatformTransactionManager tm) {
        this.json = json; this.signer = signer; this.props = props; this.mapper = mapper;
        this.tx = new TransactionTemplate(tm);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override public ExtSystem system() { return ExtSystem.EINVOICE; }

    static final class Fail extends RuntimeException {
        final String code;
        Fail(String code, String msg) { super(msg, null, false, false); this.code = code; }
    }

    @Override
    public String handle(String op, String body) {
        JsonNode r, biz;
        try {
            r = json.readTree(body);
            biz = json.readTree(r.path("biz_content").asString("{}"));
        } catch (RuntimeException e) { return errorResponse(body, "4000", "报文格式错误"); }
        if (!signer.verify(ExtSystem.EINVOICE, r)) return errorResponse(body, "4001", "签名错误");
        if (!props.einvoice().sellerTaxNo().equals(r.path("seller_tax_no").asString())) return errorResponse(body, "4002", "销售方纳税人识别号未开通");
        try {
            ObjectNode out = tx.execute(s -> switch (op) {
                case "einv.issue" -> issue(biz);
                case "einv.red" -> red(biz);
                case "einv.query" -> query(biz);
                default -> throw new Fail("4004", "不支持的接口：" + op);
            });
            return reply("0000", "成功", out);
        } catch (Fail f) {
            return errorResponse(body, f.code, f.getMessage());
        }
    }

    @Override
    public String errorResponse(String body, String code, String message) { return reply(code, message, null); }

    private String reply(String code, String msg, ObjectNode biz) {
        ObjectNode n = json.createObjectNode().put("code", code).put("msg", msg).put("nonce_str", UUID.randomUUID().toString().replace("-", ""))
                .put("biz_content", biz == null ? null : json.writeValueAsString(biz));
        return json.writeValueAsString(signer.signed(ExtSystem.EINVOICE, n));
    }

    private static BigDecimal dec(JsonNode n, String k) {
        try { return new BigDecimal(n.path(k).asString("")); } catch (NumberFormatException e) { throw new Fail("4000", "数值格式错误：" + k); }
    }

    /** 发票号码：2 位年份 + 2 位省代码 + 1 位开票渠道 + 15 位顺序号。 */
    private String nextNo() {
        String prefix = String.format("%02d", LocalDateTime.now().getYear() % 100) + "44" + "1";
        return prefix + String.format("%015d", mapper.countByPrefix(prefix) + 1);
    }

    private SimEInvoice byReq(String reqNo) {
        return mapper.selectOne(new LambdaQueryWrapper<SimEInvoice>().eq(SimEInvoice::getReqNo, reqNo));
    }

    private ObjectNode issue(JsonNode b) {
        String reqNo = b.path("invoice_req_no").asString("");
        if (reqNo.isBlank() || reqNo.length() > 40) throw new Fail("4000", "开票请求流水号为空或超长");
        BigDecimal total = dec(b, "total_amount");
        SimEInvoice exist = byReq(reqNo);
        if (exist != null) {
            if (exist.getTotalAmount().compareTo(total) != 0) throw new Fail("4100", "请求流水号已使用且金额不同");
            return out(exist);
        }
        String buyerType = b.path("buyer_type").asString("PERSON");
        String buyerName = b.path("buyer_name").asString("");
        if (buyerName.isBlank()) throw new Fail("4000", "购买方名称不能为空");
        String taxNo = b.path("buyer_tax_no").asString("");
        if ("ORG".equals(buyerType) && !taxNo.matches("[0-9A-Z]{15}|[0-9A-Z]{18}|[0-9A-Z]{20}")) throw new Fail("4101", "单位购买方纳税人识别号不正确");
        JsonNode items = b.path("items");
        if (!items.isArray() || items.isEmpty()) throw new Fail("4000", "发票明细不能为空");
        if (items.size() > 2000) throw new Fail("4000", "发票明细行数超过上限");
        BigDecimal sum = BigDecimal.ZERO, tax = BigDecimal.ZERO;
        for (JsonNode i : items) {
            if (i.path("name").asString("").isBlank()) throw new Fail("4000", "明细项目名称不能为空");
            BigDecimal qty = dec(i, "qty"), price = dec(i, "price"), amt = dec(i, "amount");
            if (qty.multiply(price).setScale(2, RoundingMode.HALF_UP).subtract(amt).abs().compareTo(new BigDecimal("0.01")) > 0)
                throw new Fail("4102", "明细金额与数量×单价不符：" + i.path("name").asString());
            BigDecimal rate = i.hasNonNull("tax_rate") ? dec(i, "tax_rate") : BigDecimal.ZERO;
            // 价税合计 → 税额 = 金额 / (1+税率) × 税率
            tax = tax.add(amt.multiply(rate).divide(BigDecimal.ONE.add(rate), 2, RoundingMode.HALF_UP));
            sum = sum.add(amt);
        }
        if (sum.compareTo(total) != 0) throw new Fail("4103", "价税合计与明细合计不一致（明细合计 " + sum + "）");
        SimEInvoice e = new SimEInvoice();
        e.setReqNo(reqNo); e.setInvoiceNo(nextNo()); e.setInvoiceType("BLUE"); e.setStatus("ISSUED");
        e.setSellerTaxNo(props.einvoice().sellerTaxNo()); e.setBuyerType(buyerType); e.setBuyerName(buyerName);
        e.setBuyerTaxNo(taxNo.isBlank() ? null : taxNo); e.setTotalAmount(total); e.setTaxAmount(tax);
        e.setItemsJson(json.writeValueAsString(items)); e.setRemark(b.path("remark").asString(null)); e.setDrawer(b.path("drawer").asString(null));
        e.setIssuedAt(LocalDateTime.now());
        mapper.insert(e);
        return out(e);
    }

    private ObjectNode red(JsonNode b) {
        String reqNo = b.path("red_req_no").asString("");
        if (reqNo.isBlank()) throw new Fail("4000", "红冲请求流水号不能为空");
        SimEInvoice exist = byReq(reqNo);
        if (exist != null) return out(exist);
        String origNo = b.path("orig_invoice_no").asString("");
        SimEInvoice orig = mapper.selectOne(new LambdaQueryWrapper<SimEInvoice>().eq(SimEInvoice::getInvoiceNo, origNo));
        if (orig == null || !"BLUE".equals(orig.getInvoiceType())) throw new Fail("4200", "蓝字发票不存在：" + origNo);
        if (!"ISSUED".equals(orig.getStatus())) throw new Fail("4201", "该发票已红冲");
        String reason = b.path("reason").asString("");
        if (reason.isBlank()) throw new Fail("4000", "红冲原因不能为空");
        SimEInvoice e = new SimEInvoice();
        e.setReqNo(reqNo); e.setInvoiceNo(nextNo()); e.setInvoiceType("RED"); e.setStatus("ISSUED"); e.setOrigInvoiceNo(origNo);
        e.setSellerTaxNo(orig.getSellerTaxNo()); e.setBuyerType(orig.getBuyerType()); e.setBuyerName(orig.getBuyerName());
        e.setBuyerTaxNo(orig.getBuyerTaxNo()); e.setTotalAmount(orig.getTotalAmount().negate()); e.setTaxAmount(orig.getTaxAmount().negate());
        e.setItemsJson(orig.getItemsJson()); e.setRedReason(reason); e.setIssuedAt(LocalDateTime.now());
        mapper.insert(e);
        orig.setStatus("RED");
        orig.setRedReason(reason);
        mapper.updateById(orig);
        return out(e);
    }

    private ObjectNode query(JsonNode b) {
        SimEInvoice e = byReq(b.path("invoice_req_no").asString(""));
        if (e == null) {
            ObjectNode n = json.createObjectNode();
            n.putNull("invoice_no");
            return n;
        }
        return out(e);
    }

    private ObjectNode out(SimEInvoice e) {
        return json.createObjectNode().put("invoice_req_no", e.getReqNo()).put("invoice_no", e.getInvoiceNo()).put("invoice_type", e.getInvoiceType())
                .put("status", e.getStatus()).put("orig_invoice_no", e.getOrigInvoiceNo()).put("total_amount", e.getTotalAmount())
                .put("tax_amount", e.getTaxAmount()).put("issued_at", e.getIssuedAt().format(TIME))
                .put("file_url", "simeinv://pdf/" + e.getInvoiceNo());
    }
}

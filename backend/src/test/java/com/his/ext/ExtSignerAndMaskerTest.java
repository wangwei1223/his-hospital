package com.his.ext;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExtSignerAndMaskerTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final ExtProperties props = new ExtProperties(Map.of(), null,
            new ExtProperties.Payment("M1", "test-key-1"), new ExtProperties.EInvoice("A1", "test-key-2", "S", "T"));
    private final ExtSigner signer = new ExtSigner(props);

    @Test
    void canonicalSkipsSignEmptyAndContainers() {
        ObjectNode n = json.createObjectNode().put("b", "2").put("a", "1").put("sign", "x").put("empty", "");
        n.putNull("nul");
        n.putArray("arr").add(1);
        assertEquals("a=1&b=2", ExtSigner.canonical(n));
    }

    @Test
    void signVerifyAndTamperDetection() {
        ObjectNode n = signer.signed(ExtSystem.PAYMENT, json.createObjectNode().put("out_trade_no", "T1").put("total_fee", 100));
        assertTrue(signer.verify(ExtSystem.PAYMENT, n));
        assertFalse(signer.verify(ExtSystem.EINVOICE, n), "different system key must not verify");
        n.put("total_fee", 1);
        assertFalse(signer.verify(ExtSystem.PAYMENT, n));
    }

    @Test
    void realModeWithoutKeyFailsFast() {
        var real = new ExtProperties(Map.of(ExtSystem.PAYMENT, "REAL"), null, new ExtProperties.Payment("M1", ""),
                new ExtProperties.EInvoice("A1", "k", "S", "T"));
        assertThrows(IllegalStateException.class, () -> new ExtSigner(real));
    }

    @Test
    void masksSensitiveFieldsIncludingNestedBizContent() {
        String body = "{\"input\":{\"data\":{\"mdtrt_cert_no\":\"44030519750312901X\",\"psn_name\":\"张建国\"}},"
                + "\"auth_code\":\"134567890123456789\",\"biz_content\":\"{\\\"buyer_name\\\":\\\"李秀英\\\",\\\"total_amount\\\":51.8}\"}";
        String m = PayloadMasker.mask(json, body);
        assertFalse(m.contains("44030519750312901X"));
        assertTrue(m.contains("440***********901X"));
        assertFalse(m.contains("张建国"));
        assertTrue(m.contains("张**"));
        assertFalse(m.contains("134567890123456789"));
        assertFalse(m.contains("李秀英"));
        assertTrue(m.contains("51.8"));
        assertEquals("not json", PayloadMasker.mask(json, "not json"));
    }

    /** 联调演练结果是 HIS 内部对象（驼峰字段名），也要按同一规则脱敏（DEF-001）。 */
    record Person(String psnNo, String psnName, String certno, String gend, Map<String, String> buyer) {}

    @Test
    void masksParsedObjectsWithCamelCaseKeys() {
        var n = PayloadMasker.maskTree(json, new Person("P001", "王小明", "110101199003071234", "1",
                Map.of("buyerName", "李四", "buyerPhone", "13800001234")));
        assertEquals("王**", n.get("psnName").asString());
        assertEquals("110***********1234", n.get("certno").asString());
        assertEquals("李*", n.get("buyer").get("buyerName").asString());
        assertEquals("138****1234", n.get("buyer").get("buyerPhone").asString());
        assertEquals("P001", n.get("psnNo").asString());
        assertEquals("1", n.get("gend").asString());
        assertNull(PayloadMasker.maskTree(json, null));
    }
}

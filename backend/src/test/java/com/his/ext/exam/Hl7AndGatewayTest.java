package com.his.ext.exam;

import com.his.ext.ExtSystem;
import com.his.ext.PayloadMasker;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class Hl7AndGatewayTest {
    @Test
    void escapeRoundTrip() {
        String raw = "A|B^C~D\\E&F\n第二行";
        String e = Hl7.esc(raw);
        assertFalse(e.contains("|") || e.contains("^") || e.contains("~") || e.contains("&") || e.contains("\n"));
        assertEquals(raw, Hl7.unesc(e));
    }

    @Test
    void buildAndParseFieldPositions() {
        Hl7.Builder b = Hl7.message("HIS", "H1", "LIS", "LAB", "ORM^O01", "C1");
        b.seg("PID").set(1, "1").comp(3, "0000000201", "", "", "HIS", "MR").text(5, "张三").set(7, "19800102").set(8, "M");
        b.seg("ORC").set(1, "NW").text(2, "SQ0000000001").comp(16, "", "原因|含分隔符");
        Hl7.Msg m = Hl7.parse(b.build());
        assertEquals("ORM^O01", m.type());
        assertEquals("C1", m.controlId());
        assertEquals("HIS", m.first("MSH").get(3));
        assertEquals("0000000201", m.first("PID").comp(3, 1));
        assertEquals("MR", m.first("PID").comp(3, 5));
        assertEquals("张三", m.first("PID").get(5));
        assertEquals("原因|含分隔符", m.first("ORC").comp(16, 2));
        assertEquals("", m.first("PID").get(30));
    }

    @Test
    void decodeStatusAndReport() {
        Hl7.Builder s = Hl7.message("LIS", "LAB", "HIS", "", "ORM^O01", "S1");
        s.seg("ORC").set(1, "SC").text(2, "SQ1").text(3, "L1").set(5, "RJ").set(9, "20261223101500").comp(16, "", "溶血");
        ExamGateway.Event e = ExamGateway.decode(ExtSystem.LIS, Hl7.parse(s.build()));
        assertEquals("REJECTED", e.type());
        assertEquals("溶血", e.reason());
        assertEquals(LocalDateTime.of(2026, 12, 23, 10, 15), e.at());

        Hl7.Builder r = Hl7.message("LIS", "LAB", "HIS", "", "ORU^R01", "S2");
        r.seg("ORC").set(1, "RE").text(2, "SQ1").text(3, "L1").set(5, "CM");
        r.seg("OBR").set(1, "1").text(2, "SQ1").comp(4, "90000058", "血钾测定", "HIS").text(20, "RL1").set(22, "20261223110000").set(25, "F")
                .comp(32, "", "程立").comp(33, "", "欧阳琪");
        r.seg("OBX").set(1, "1").set(2, "NM").comp(3, "K", "钾", "LIS", "", "Potassium").text(5, "6.80").text(6, "mmol/L")
                .text(7, "3.50-5.30").set(8, "HH").set(11, "F");
        ExamGateway.Event rep = ExamGateway.decode(ExtSystem.LIS, Hl7.parse(r.build()));
        assertEquals("REPORTED", rep.type());
        ExamGateway.Report x = rep.report();
        assertEquals("RESULT", x.kind());
        assertTrue(x.abnormal() && x.critical());
        assertEquals("程立", x.reporter());
        assertEquals(1, x.results().size());
        ExamGateway.Result k = x.results().getFirst();
        assertEquals("90000058", k.itemCode());
        assertEquals("Potassium", k.nameEn());
        assertTrue(k.critical());

        Hl7.Builder t = Hl7.message("PACS", "RAD", "HIS", "", "ORU^R01", "S3");
        t.seg("ORC").set(1, "RE").text(2, "SQ2").text(3, "P1");
        t.seg("OBR").set(1, "1").comp(4, "90000082", "X线摄影（胸部）").set(25, "C");
        t.seg("OBX").set(1, "1").set(2, "TX").comp(3, "FINDINGS", "检查所见").text(5, "两肺纹理清晰\n心影正常");
        t.seg("OBX").set(1, "2").set(2, "TX").comp(3, "IMPRESSION", "诊断意见").text(5, "右下肺炎症").set(8, "A");
        t.seg("OBX").set(1, "3").set(2, "NM").comp(3, "IMGCNT", "图像数").set(5, "2");
        ExamGateway.Report tx = ExamGateway.decode(ExtSystem.PACS, Hl7.parse(t.build())).report();
        assertEquals("TEXT", tx.kind());
        assertEquals("两肺纹理清晰\n心影正常", tx.findings());
        assertTrue(tx.abnormal());
        assertFalse(tx.critical());
        assertTrue(tx.corrected());
        assertEquals(2, tx.imageCount());
        assertEquals("P1", tx.accessionNo());
    }

    @Test
    void maskerHidesPatientNameInHl7() {
        Hl7.Builder b = Hl7.message("HIS", "", "LIS", "", "ORM^O01", "C1");
        b.seg("PID").set(1, "1").comp(3, "0000000201").text(5, "欧阳明").set(13, "13800138000");
        String masked = PayloadMasker.mask(JsonMapper.builder().build(), b.build());
        assertFalse(masked.contains("欧阳明"));
        assertTrue(masked.contains("PID|1||0000000201||欧**"));
        assertFalse(masked.contains("13800138000"));
    }
}

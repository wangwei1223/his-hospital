package com.his.emr;

import com.his.common.exception.BizException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class StructuredExtractorTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void extractsControlsIncludingTablesAndSelectCodes() {
        String doc = """
            {"header":[{"type":"control","value":"","control":{"type":"text","conceptId":"PATIENT_NAME","value":[{"value":"张建国"}]}}],
             "main":[
               {"value":"主诉："},
               {"type":"control","value":"","control":{"type":"text","conceptId":"CHIEF_COMPLAINT","required":true,"value":[{"value":"咳嗽"},{"value":"3天"}]}},
               {"type":"table","value":"","trList":[{"tdList":[{"value":[
                  {"type":"control","value":"","control":{"type":"number","conceptId":"BODY_TEMP","value":[{"value":"38.5"}]}}]}]}]},
               {"type":"control","value":"","control":{"type":"select","conceptId":"ALLERGY_FLAG","code":"1",
                  "valueSets":[{"code":"0","value":"无"},{"code":"1","value":"有"}],"value":null}},
               {"type":"control","value":"","control":{"type":"checkbox","conceptId":"TREATMENT_TYPE","code":"MED,EXAM",
                  "valueSets":[{"code":"MED","value":"药物治疗"},{"code":"EXAM","value":"检查检验"},{"code":"ADMIT","value":"收入院"}],
                  "value":[{"value":"药物治疗"},{"value":"检查检验"},{"value":"收入院"}]}},
               {"type":"control","value":"","control":{"type":"checkbox","conceptId":"EMPTY_CHOICE","code":"","required":true,
                  "valueSets":[{"code":"A","value":"甲"}],"value":[{"value":"甲"}]}},
               {"type":"control","value":"","control":{"type":"text","conceptId":"DIAGNOSIS","required":true,"value":null}},
               {"type":"control","value":"","control":{"type":"text","conceptId":"HIDDEN_ITEM","required":true,"hide":true,"value":null}},
               {"type":"control","value":"","control":{"type":"text","conceptId":"PATIENT_NAME","value":[{"value":"张建国"}]}}
             ],"footer":[]}
            """;
        StructuredExtractor.Result r = StructuredExtractor.extract(json, doc);
        assertEquals("咳嗽3天", r.values().get("CHIEF_COMPLAINT").text());
        assertEquals("38.5", r.values().get("BODY_TEMP").text());
        assertEquals("有", r.values().get("ALLERGY_FLAG").text());
        assertEquals("1", r.values().get("ALLERGY_FLAG").code());
        assertEquals("张建国", r.values().get("PATIENT_NAME").text());
        // 必填未填：未勾选的必选项、诊断；隐藏的必填项不算
        assertEquals("药物治疗、检查检验", r.values().get("TREATMENT_TYPE").text());
        assertEquals("", r.values().get("EMPTY_CHOICE").text());
        assertEquals(java.util.List.of("EMPTY_CHOICE", "DIAGNOSIS"), r.missingRequired());
    }

    @Test
    void rejectsNonEditorContent() {
        assertThrows(BizException.class, () -> StructuredExtractor.extract(json, "not json"));
        assertThrows(BizException.class, () -> StructuredExtractor.extract(json, "{\"foo\":1}"));
        assertThrows(BizException.class, () -> StructuredExtractor.extract(json, "[1,2]"));
    }
}

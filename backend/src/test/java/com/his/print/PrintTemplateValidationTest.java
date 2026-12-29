package com.his.print;

import com.his.common.exception.BizException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrintTemplateValidationTest {
    private final PrintTemplateService s = new PrintTemplateService(null, null, null);

    @Test
    void acceptsValidLayout() {
        assertDoesNotThrow(() -> s.validateContent("{\"elements\":[{\"type\":\"text\",\"x\":1,\"y\":2,\"w\":10,\"h\":5,\"text\":\"{{patient.name}}\"},"
                + "{\"type\":\"table\",\"x\":0,\"y\":10,\"w\":50,\"h\":40,\"columns\":[{\"title\":\"a\",\"width\":10}]}]}"));
        assertDoesNotThrow(() -> s.validateContent("{\"elements\":[]}"));
    }

    @Test
    void rejectsInvalidLayout() {
        for (String bad : new String[]{"not json", "[]", "{}", "{\"elements\":{}}",
                "{\"elements\":[{\"type\":\"script\"}]}",
                "{\"elements\":[{\"type\":\"text\",\"x\":\"1\"}]}",
                "{\"elements\":[{\"type\":\"table\"}]}"}) {
            BizException e = assertThrows(BizException.class, () -> s.validateContent(bad), bad);
            assertEquals("print.invalidContent", e.getMessageKey());
        }
        assertEquals("print.contentTooLarge",
                assertThrows(BizException.class, () -> s.validateContent("x".repeat(PrintTemplateService.MAX_CONTENT + 1))).getMessageKey());
    }
}

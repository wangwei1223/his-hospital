package com.his.imports;

import com.his.common.exception.BizException;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static com.his.imports.ImportColumn.*;
import static org.junit.jupiter.api.Assertions.*;

class ExcelIOTest {
    static final List<ImportColumn> COLS = List.of(
            text("code", "编码", "Code", 8),
            text("name", "名称", "Name", 20).required(),
            options("kind", "类别", "Kind", opt("A", "甲类", "Class A"), opt("B", "乙类", "Class B")).required(),
            integer("level", "级别", "Level"),
            decimal("qty", "数量", "Quantity"),
            date("day", "日期", "Date"),
            dateTime("at", "时间", "Time"),
            bool("active", "是否启用", "Active"));

    static final ImportType TYPE = new ImportType() {
        public String code() { return "T"; }
        public String group() { return "X"; }
        public String name(boolean en) { return en ? "Test" : "测试"; }
        public String permission() { return "x"; }
        public List<ImportColumn> columns() { return COLS; }
        public List<String> notes(boolean en) { return List.of("note"); }
        public int sortNo() { return 0; }
        public Outcome apply(ImportRow row, Map<String, Object> state) { return Outcome.CREATED; }
    };
    static final Map<String, List<Option>> OPTS = Map.of("kind", COLS.get(2).options());

    private static byte[] fill(byte[] template, Object[][] rows) throws Exception {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(template)); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.getSheetAt(0);
            CellStyle dateStyle = wb.createCellStyle();
            dateStyle.setDataFormat(wb.createDataFormat().getFormat("yyyy-mm-dd"));
            for (int r = 0; r < rows.length; r++) {
                Row row = s.createRow(r + 1);
                for (int c = 0; c < rows[r].length; c++) {
                    Object v = rows[r][c];
                    if (v == null) continue;
                    Cell cell = row.createCell(c);
                    if (v instanceof Number n) cell.setCellValue(n.doubleValue());
                    else if (v instanceof LocalDate d) { cell.setCellValue(d); cell.setCellStyle(dateStyle); }
                    else if (v instanceof Boolean b) cell.setCellValue(b);
                    else cell.setCellValue(String.valueOf(v));
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static String msg(String key, Object[] args) { return key; }

    @Test
    void templateRoundTrip() throws Exception {
        byte[] tpl = ExcelIO.template(TYPE, OPTS, false, ExcelIOTest::msg);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(tpl))) {
            assertEquals("名称 *", wb.getSheetAt(0).getRow(0).getCell(1).getStringCellValue());
            assertTrue(wb.isSheetHidden(2));
            assertEquals(1, wb.getSheetAt(0).getDataValidations().stream().filter(v -> v.getRegions().getCellRangeAddress(0).getFirstColumn() == 2).count());
        }
        byte[] file = fill(tpl, new Object[][]{
                {"0012", "阿司匹林", "甲类", 2, 1.5, LocalDate.of(2026, 3, 1), "2026-03-01 08:30", "是"},
                {123, "  B 名称 ", "b", "3", "1,200.25", "2026/3/2", "2026-03-02", true},
                {},                                                     // 空行跳过
                {null, null, "丙类", 1.5, "x", "2026-13-01", "bad", "也许"},
                {"123456789", "名称", "A"}});
        ExcelIO.Parsed p = ExcelIO.parse(file, COLS, OPTS, false);
        assertEquals(4, p.rows().size());
        ImportRow r1 = p.rows().get(0);
        assertEquals("0012", r1.str("code"));
        assertEquals("A", r1.str("kind"));
        assertEquals(2, r1.integer("level"));
        assertEquals(new BigDecimal("1.5"), r1.dec("qty"));
        assertEquals(LocalDate.of(2026, 3, 1), r1.date("day"));
        assertEquals(LocalDateTime.of(2026, 3, 1, 8, 30), r1.dateTime("at"));
        assertEquals(1, r1.flag("active"));
        ImportRow r2 = p.rows().get(1);
        assertEquals("123", r2.str("code"));
        assertEquals("B 名称", r2.str("name"));
        assertEquals("B", r2.str("kind"));
        assertEquals(new BigDecimal("1200.25"), r2.dec("qty"));
        assertEquals(LocalDateTime.of(2026, 3, 2, 0, 0), r2.dateTime("at"));
        assertEquals(1, r2.flag("active"));
        // 第 5 行（Excel 行号）：必填、选项、整数、数字、日期、时间、是否
        assertEquals(java.util.Set.of(5, 6), p.badRows());
        List<String> row5 = p.errors().stream().filter(e -> e.row() == 5).map(e -> e.column() + ":" + e.key()).toList();
        assertEquals(List.of("名称:import.cell.required", "类别:import.cell.option", "级别:import.cell.int", "数量:import.cell.decimal",
                "日期:import.cell.date", "时间:import.cell.datetime", "是否启用:import.cell.bool"), row5);
        assertTrue(p.errors().stream().anyMatch(e -> e.row() == 6 && e.key().equals("import.cell.tooLong")));
    }

    @Test
    void headerByEnglishNameAnyOrderAndMissingRequired() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("x");
            s.createRow(0).createCell(0).setCellValue("说明文字");
            Row h = s.createRow(2);
            h.createCell(0).setCellValue("Kind *");
            h.createCell(1).setCellValue("name");
            h.createCell(2).setCellValue("备注");
            Row d = s.createRow(3);
            d.createCell(0).setCellValue("Class B");
            d.createCell(1).setCellValue("x");
            wb.write(out);
            ExcelIO.Parsed p = ExcelIO.parse(out.toByteArray(), COLS, OPTS, true);
            assertEquals("B", p.rows().getFirst().str("kind"));
            assertEquals(List.of("备注"), p.ignoredColumns());
            assertFalse(p.rows().getFirst().has("code"));
        }
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Row h = wb.createSheet("x").createRow(0);
            h.createCell(0).setCellValue("名称");
            wb.getSheetAt(0).createRow(1).createCell(0).setCellValue("x");
            wb.write(out);
            BizException e = assertThrows(BizException.class, () -> ExcelIO.parse(out.toByteArray(), COLS, OPTS, false));
            assertEquals("import.missingColumns", e.getMessageKey());
        }
        BizException bad = assertThrows(BizException.class, () -> ExcelIO.parse("not excel".getBytes(), COLS, OPTS, false));
        assertEquals("import.badFile", bad.getMessageKey());
    }
}

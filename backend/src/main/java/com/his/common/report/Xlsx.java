package com.his.common.report;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 简单报表导出：一个工作簿多张表，每张表 = 标题行 + 表头 + 数据行 + 可选合计行。
 * BigDecimal 按金额格式，Number 按数字，其余按文本；合计行加粗。
 */
public final class Xlsx {
    public record Table(String sheetName, String title, List<String> heads, List<Integer> widths, List<List<Object>> rows, List<Object> total) {}

    private final List<Table> tables = new ArrayList<>();

    public Xlsx add(Table t) { tables.add(t); return this; }

    public static Table table(String sheet, String title, List<String> heads, List<Integer> widths, List<List<Object>> rows, List<Object> total) {
        return new Table(sheet, title, heads, widths, rows, total);
    }

    public byte[] bytes() {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle titleStyle = wb.createCellStyle();
            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 13);
            titleStyle.setFont(big);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            head.setAlignment(HorizontalAlignment.CENTER);
            head.setVerticalAlignment(VerticalAlignment.CENTER);
            head.setWrapText(true);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setBorderBottom(BorderStyle.THIN);
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            CellStyle pct = wb.createCellStyle();
            pct.setDataFormat(wb.createDataFormat().getFormat("0.00%"));
            CellStyle boldText = wb.createCellStyle();
            boldText.setFont(bold);
            boldText.setBorderTop(BorderStyle.THIN);
            CellStyle moneyBold = wb.createCellStyle();
            moneyBold.cloneStyleFrom(money);
            moneyBold.setFont(bold);
            moneyBold.setBorderTop(BorderStyle.THIN);
            int idx = 0;
            for (Table t : tables) {
                String name = WorkbookUtil.createSafeSheetName(t.sheetName() == null || t.sheetName().isBlank() ? "Sheet" + (++idx) : t.sheetName());
                if (wb.getSheet(name) != null) name = WorkbookUtil.createSafeSheetName(name + " " + (++idx));
                Sheet sh = wb.createSheet(name);
                int n = t.heads().size();
                Row tr = sh.createRow(0);
                tr.createCell(0).setCellValue(t.title());
                tr.getCell(0).setCellStyle(titleStyle);
                if (n > 1) sh.addMergedRegion(new CellRangeAddress(0, 0, 0, n - 1));
                Row h = sh.createRow(1);
                for (int i = 0; i < n; i++) {
                    Cell c = h.createCell(i);
                    c.setCellValue(t.heads().get(i));
                    c.setCellStyle(head);
                    int w = t.widths() != null && i < t.widths().size() ? t.widths().get(i) : 14;
                    sh.setColumnWidth(i, w * 256);
                }
                int r = 2;
                for (List<Object> row : t.rows()) write(sh.createRow(r++), row, money, pct, null, null);
                if (t.total() != null) write(sh.createRow(r), t.total(), moneyBold, pct, boldText, moneyBold);
                sh.createFreezePane(0, 2);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 百分比：用 Pct 包一层，按 0.00% 显示。 */
    public record Pct(BigDecimal value) {}

    private static void write(Row row, List<Object> vals, CellStyle money, CellStyle pct, CellStyle text, CellStyle num) {
        for (int i = 0; i < vals.size(); i++) {
            Object v = vals.get(i);
            Cell c = row.createCell(i);
            if (v instanceof BigDecimal b) { c.setCellValue(b.doubleValue()); c.setCellStyle(money); }
            else if (v instanceof Pct p) { if (p.value() != null) c.setCellValue(p.value().doubleValue()); c.setCellStyle(pct); }
            else if (v instanceof Number x) { c.setCellValue(x.doubleValue()); if (num != null) c.setCellStyle(num); }
            else { c.setCellValue(v == null ? "" : v.toString()); if (text != null) c.setCellStyle(text); }
        }
    }
}

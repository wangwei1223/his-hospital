package com.his.store;

import com.his.common.i18n.Messages;
import com.his.store.StoreDeptService.ConsumeReport;
import com.his.store.StoreDeptService.ConsumeRow;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;

/** 科室消耗与计费对照导出 Excel。 */
@Component
public class StoreConsumeExport {
    private static final String[] HEADS = {"consume.dept", "consume.code", "consume.name", "consume.spec", "consume.unit", "consume.billable",
            "consume.issuedQty", "consume.returnedQty", "consume.netQty", "consume.netCost", "consume.chargedQty", "consume.chargedAmount", "consume.diffQty"};
    private final Messages messages;

    public StoreConsumeExport(Messages messages) { this.messages = messages; }

    public String fileName(ConsumeReport r) { return messages.get("consume.file", String.valueOf(r.from()), String.valueOf(r.to())) + ".xlsx"; }

    public byte[] xlsx(ConsumeReport r) {
        boolean en = "en".equals(LocaleContextHolder.getLocale().getLanguage());
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet(messages.get("consume.sheet"));
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            head.setAlignment(HorizontalAlignment.CENTER);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setBorderBottom(BorderStyle.THIN);
            CellStyle qty = wb.createCellStyle();
            qty.setDataFormat(wb.createDataFormat().getFormat("#,##0.####"));
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            CellStyle diff = wb.createCellStyle();
            diff.cloneStyleFrom(qty);
            Font red = wb.createFont();
            red.setColor(IndexedColors.RED.getIndex());
            red.setBold(true);
            diff.setFont(red);
            CellStyle moneyBold = wb.createCellStyle();
            moneyBold.cloneStyleFrom(money);
            moneyBold.setFont(bold);

            Row title = sh.createRow(0);
            title.createCell(0).setCellValue(messages.get("consume.title", String.valueOf(r.from()), String.valueOf(r.to())));
            title.getCell(0).setCellStyle(head);
            sh.addMergedRegion(new CellRangeAddress(0, 0, 0, HEADS.length - 1));
            Row h = sh.createRow(1);
            for (int i = 0; i < HEADS.length; i++) {
                Cell c = h.createCell(i);
                c.setCellValue(messages.get(HEADS[i]));
                c.setCellStyle(head);
            }
            int n = 2;
            for (ConsumeRow x : r.rows()) {
                Row row = sh.createRow(n++);
                row.createCell(0).setCellValue(x.deptName() == null ? "" : x.deptName());
                row.createCell(1).setCellValue(x.itemCode());
                row.createCell(2).setCellValue(en && x.itemNameEn() != null && !x.itemNameEn().isBlank() ? x.itemNameEn() : x.itemName());
                row.createCell(3).setCellValue(x.spec() == null ? "" : x.spec());
                row.createCell(4).setCellValue(x.unit() == null ? "" : x.unit());
                row.createCell(5).setCellValue(messages.get(x.billable() ? "consume.yes" : "consume.no"));
                num(row, 6, x.issuedQty(), qty);
                num(row, 7, x.returnedQty(), qty);
                num(row, 8, x.netQty(), qty);
                num(row, 9, x.netCost(), money);
                num(row, 10, x.chargedQty(), qty);
                num(row, 11, x.chargedAmount(), money);
                if (x.diffQty() != null) num(row, 12, x.diffQty(), x.diffQty().signum() != 0 ? diff : qty);
            }
            Row t = sh.createRow(n);
            t.createCell(0).setCellValue(messages.get("consume.total"));
            t.getCell(0).setCellStyle(head);
            num(t, 9, r.netCost(), moneyBold);
            num(t, 11, r.chargedAmount(), moneyBold);
            int[] widths = {18, 12, 28, 16, 6, 8, 10, 10, 10, 12, 10, 12, 10};
            for (int i = 0; i < widths.length; i++) sh.setColumnWidth(i, widths[i] * 256);
            sh.createFreezePane(3, 2);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void num(Row row, int col, BigDecimal v, CellStyle style) {
        Cell c = row.createCell(col);
        c.setCellValue(v == null ? 0 : v.doubleValue());
        c.setCellStyle(style);
    }
}

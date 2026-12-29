package com.his.asset;

import com.his.common.i18n.Messages;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.function.Function;

/** 设备台账、月度折旧导出 Excel。 */
@Component
public class AssetExport {
    private final Messages messages;

    public AssetExport(Messages messages) { this.messages = messages; }

    private record Col<T>(String head, Function<T, Object> value, int width) {}

    public byte[] cards(List<AssetService.CardVO> rows) {
        List<Col<AssetService.CardVO>> cols = List.of(
                new Col<>("asset.x.assetNo", AssetService.CardVO::assetNo, 16),
                new Col<>("asset.x.name", c -> AssetAccess.en() && c.nameEn() != null ? c.nameEn() : c.name(), 24),
                new Col<>("asset.x.category", AssetService.CardVO::categoryName, 14),
                new Col<>("asset.x.model", AssetService.CardVO::model, 18),
                new Col<>("asset.x.brand", AssetService.CardVO::brand, 16),
                new Col<>("asset.x.serialNo", AssetService.CardVO::serialNo, 18),
                new Col<>("asset.x.status", c -> messages.get("asset.status." + c.status()), 10),
                new Col<>("asset.x.dept", AssetService.CardVO::useDeptName, 14),
                new Col<>("asset.x.keeper", AssetService.CardVO::keeper, 10),
                new Col<>("asset.x.location", AssetService.CardVO::location, 16),
                new Col<>("asset.x.startDate", c -> c.startDate() == null ? "" : c.startDate().toString(), 12),
                new Col<>("asset.x.originalValue", AssetService.CardVO::originalValue, 14),
                new Col<>("asset.x.residualRate", AssetService.CardVO::residualRate, 10),
                new Col<>("asset.x.lifeMonths", AssetService.CardVO::lifeMonths, 10),
                new Col<>("asset.x.monthlyDep", AssetService.CardVO::monthlyDep, 12),
                new Col<>("asset.x.depMonths", AssetService.CardVO::depMonths, 10),
                new Col<>("asset.x.accDep", AssetService.CardVO::accDep, 14),
                new Col<>("asset.x.netValue", AssetService.CardVO::netValue, 14),
                new Col<>("asset.x.warrantyUntil", c -> c.warrantyUntil() == null ? "" : c.warrantyUntil().toString(), 12),
                new Col<>("asset.x.supplier", AssetService.CardVO::supplierName, 18));
        return sheet(messages.get("asset.x.cardSheet"), messages.get("asset.x.cardTitle"), cols, rows, true);
    }

    public byte[] deps(String period, List<DepreciationService.DetailRow> rows) {
        List<Col<DepreciationService.DetailRow>> cols = List.of(
                new Col<>("asset.x.assetNo", DepreciationService.DetailRow::assetNo, 16),
                new Col<>("asset.x.name", DepreciationService.DetailRow::assetName, 24),
                new Col<>("asset.x.category", DepreciationService.DetailRow::categoryName, 14),
                new Col<>("asset.x.depDept", DepreciationService.DetailRow::deptName, 14),
                new Col<>("asset.x.originalValue", DepreciationService.DetailRow::originalValue, 14),
                new Col<>("asset.x.amount", DepreciationService.DetailRow::amount, 12),
                new Col<>("asset.x.accDep", DepreciationService.DetailRow::accAfter, 14),
                new Col<>("asset.x.netValue", DepreciationService.DetailRow::netAfter, 14),
                new Col<>("asset.x.monthNo", r -> r.monthNo() + " / " + r.lifeMonths(), 10));
        return sheet(messages.get("asset.x.depSheet"), messages.get("asset.x.depTitle", period), cols, rows, true);
    }

    public String cardsFile() { return messages.get("asset.x.cardFile", java.time.LocalDate.now().toString()) + ".xlsx"; }
    public String depsFile(String period) { return messages.get("asset.x.depFile", period) + ".xlsx"; }

    private <T> byte[] sheet(String name, String title, List<Col<T>> cols, List<T> rows, boolean total) {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet(name);
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            head.setAlignment(HorizontalAlignment.CENTER);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setBorderBottom(BorderStyle.THIN);
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00##"));
            CellStyle moneyBold = wb.createCellStyle();
            moneyBold.cloneStyleFrom(money);
            moneyBold.setFont(bold);

            Row t = sh.createRow(0);
            t.createCell(0).setCellValue(title);
            t.getCell(0).setCellStyle(head);
            sh.addMergedRegion(new CellRangeAddress(0, 0, 0, cols.size() - 1));
            Row h = sh.createRow(1);
            for (int i = 0; i < cols.size(); i++) {
                Cell c = h.createCell(i);
                c.setCellValue(messages.get(cols.get(i).head()));
                c.setCellStyle(head);
                sh.setColumnWidth(i, cols.get(i).width() * 256);
            }
            int n = 2;
            BigDecimal[] sums = new BigDecimal[cols.size()];
            for (T r : rows) {
                Row row = sh.createRow(n++);
                for (int i = 0; i < cols.size(); i++) {
                    Object v = cols.get(i).value().apply(r);
                    Cell c = row.createCell(i);
                    if (v instanceof BigDecimal b) {
                        c.setCellValue(b.doubleValue());
                        c.setCellStyle(money);
                        sums[i] = sums[i] == null ? b : sums[i].add(b);
                    } else if (v instanceof Number x) c.setCellValue(x.doubleValue());
                    else c.setCellValue(v == null ? "" : v.toString());
                }
            }
            if (total && !rows.isEmpty()) {
                Row row = sh.createRow(n);
                row.createCell(0).setCellValue(messages.get("asset.x.total", rows.size()));
                row.getCell(0).setCellStyle(head);
                for (int i = 0; i < cols.size(); i++) {
                    String k = cols.get(i).head();
                    boolean summable = k.endsWith("originalValue") || k.endsWith("accDep") || k.endsWith("netValue") || k.endsWith("amount")
                            || k.endsWith("monthlyDep");
                    if (sums[i] != null && summable) {
                        Cell c = row.createCell(i);
                        c.setCellValue(sums[i].doubleValue());
                        c.setCellStyle(moneyBold);
                    }
                }
            }
            sh.createFreezePane(0, 2);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

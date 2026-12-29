package com.his.common.report;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * 进销存汇总（药库、药房共用）：期初 + 本期各类收发 = 期末，数量按最小单位，金额按批次进价。
 * 由各模块按自己的流水表查出"期初合计"与"本期按流水类型合计"，这里归类、补品名、算合计并导出 Excel。
 */
public final class StockLedger {
    private StockLedger() {}

    /** dir：IN 收入（显示正数）/ OUT 发出（流水为负，取反显示为正数）/ BOTH 双向（带符号，如盘点损益）。 */
    public record Category(String key, String dir, Set<String> types) {}
    public record Cell(BigDecimal qty, BigDecimal cost) {
        static final Cell ZERO = new Cell(BigDecimal.ZERO, BigDecimal.ZERO);
        Cell add(BigDecimal q, BigDecimal c) { return new Cell(qty.add(q), cost.add(c)); }
        boolean zero() { return qty.signum() == 0 && cost.signum() == 0; }
    }
    public record Item(String name, String nameEn, String spec, String unit) {}
    public record CategoryVO(String key, String dir) {}
    public record Row(String itemCode, String itemName, String itemNameEn, String spec, String unit, Cell open, Map<String, Cell> moves, Cell close) {}
    public record Report(Long deptId, String deptName, String itemKind, LocalDate from, LocalDate to, List<CategoryVO> categories, List<Row> rows, Row total) {}

    /** 一行原始合计：期初（type 为 null）或本期某流水类型。 */
    public record Raw(String code, String type, BigDecimal qty, BigDecimal cost) {}

    public static Report build(Long deptId, String deptName, String itemKind, LocalDate from, LocalDate to, List<Category> cats,
                               List<Raw> opening, List<Raw> period, Function<Collection<String>, Map<String, Item>> items) {
        Map<String, String> catOf = new HashMap<>();
        Map<String, String> dirOf = new LinkedHashMap<>();
        for (Category c : cats) { dirOf.put(c.key(), c.dir()); c.types().forEach(t -> catOf.put(t, c.key())); }
        boolean other = period.stream().anyMatch(r -> !catOf.containsKey(r.type()));
        if (other) dirOf.put("OTHER", "BOTH");
        Map<String, Cell> open = new TreeMap<>();
        Map<String, Map<String, Cell>> moves = new TreeMap<>();
        for (Raw r : opening) open.merge(r.code(), new Cell(nz(r.qty()), nz(r.cost())), (a, b) -> a.add(b.qty(), b.cost()));
        for (Raw r : period) {
            String cat = catOf.getOrDefault(r.type(), "OTHER");
            BigDecimal sign = "OUT".equals(dirOf.get(cat)) ? BigDecimal.ONE.negate() : BigDecimal.ONE;
            moves.computeIfAbsent(r.code(), k -> new LinkedHashMap<>()).merge(cat, new Cell(nz(r.qty()).multiply(sign), nz(r.cost()).multiply(sign)),
                    (a, b) -> a.add(b.qty(), b.cost()));
        }
        Set<String> codes = new TreeSet<>(open.keySet());
        codes.addAll(moves.keySet());
        Map<String, Item> im = items.apply(codes);
        List<Row> rows = new ArrayList<>();
        Cell tOpen = Cell.ZERO, tClose = Cell.ZERO;
        Map<String, Cell> tMoves = new LinkedHashMap<>();
        for (String code : codes) {
            Cell o = open.getOrDefault(code, Cell.ZERO);
            Map<String, Cell> m = moves.getOrDefault(code, Map.of());
            Cell c = o;
            for (var e : m.entrySet()) {
                BigDecimal sign = "OUT".equals(dirOf.get(e.getKey())) ? BigDecimal.ONE.negate() : BigDecimal.ONE;
                c = c.add(e.getValue().qty().multiply(sign), e.getValue().cost().multiply(sign));
            }
            if (o.zero() && c.zero() && m.values().stream().allMatch(Cell::zero)) continue;
            Item it = im.get(code);
            Map<String, Cell> mr = new LinkedHashMap<>();
            for (String k : dirOf.keySet()) mr.put(k, round(m.getOrDefault(k, Cell.ZERO)));
            rows.add(new Row(code, it == null ? code : it.name(), it == null ? null : it.nameEn(), it == null ? null : it.spec(),
                    it == null ? null : it.unit(), round(o), mr, round(c)));
            tOpen = tOpen.add(BigDecimal.ZERO, o.cost());
            tClose = tClose.add(BigDecimal.ZERO, c.cost());
            for (var e : mr.entrySet()) tMoves.merge(e.getKey(), new Cell(BigDecimal.ZERO, e.getValue().cost()), (a, b) -> a.add(b.qty(), b.cost()));
        }
        Map<String, Cell> tm = new LinkedHashMap<>();
        for (String k : dirOf.keySet()) tm.put(k, round(tMoves.getOrDefault(k, Cell.ZERO)));
        Row total = new Row(null, null, null, null, null, round(tOpen), tm, round(tClose));
        return new Report(deptId, deptName, itemKind, from, to, dirOf.entrySet().stream().map(e -> new CategoryVO(e.getKey(), e.getValue())).toList(), rows, total);
    }

    /** 导出 Excel：label(key) 取列名与分类名（分类键为 ledger.cat.{key}）；en 时品名优先英文。 */
    public static byte[] xlsx(Report r, Function<String, String> label, boolean en, BiFunction<String, Object[], String> msg) {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet(label.apply("ledger.sheet"));
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            head.setAlignment(HorizontalAlignment.CENTER);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setBorderBottom(BorderStyle.THIN);
            CellStyle qty = wb.createCellStyle();
            qty.setDataFormat(wb.createDataFormat().getFormat("#,##0.####"));
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            CellStyle moneyBold = wb.createCellStyle();
            moneyBold.cloneStyleFrom(money);
            moneyBold.setFont(bold);

            org.apache.poi.ss.usermodel.Row title = sh.createRow(0);
            title.createCell(0).setCellValue(msg.apply("ledger.title", new Object[]{r.deptName(), String.valueOf(r.from()), String.valueOf(r.to())}));
            title.getCell(0).setCellStyle(head);
            List<String> groups = new ArrayList<>();
            groups.add(label.apply("ledger.open"));
            for (CategoryVO c : r.categories()) groups.add(label.apply("ledger.cat." + c.key()));
            groups.add(label.apply("ledger.close"));
            org.apache.poi.ss.usermodel.Row g = sh.createRow(1), h = sh.createRow(2);
            String[] fixed = {label.apply("ledger.code"), label.apply("ledger.name"), label.apply("ledger.spec"), label.apply("ledger.unit")};
            for (int i = 0; i < fixed.length; i++) {
                cell(g, i, fixed[i], head);
                cell(h, i, "", head);
                sh.addMergedRegion(new CellRangeAddress(1, 2, i, i));
            }
            int col = fixed.length;
            for (String grp : groups) {
                cell(g, col, grp, head);
                cell(g, col + 1, "", head);
                sh.addMergedRegion(new CellRangeAddress(1, 1, col, col + 1));
                cell(h, col, label.apply("ledger.qty"), head);
                cell(h, col + 1, label.apply("ledger.cost"), head);
                col += 2;
            }
            sh.addMergedRegion(new CellRangeAddress(0, 0, 0, col - 1));
            int rowNo = 3;
            for (Row x : r.rows()) {
                org.apache.poi.ss.usermodel.Row row = sh.createRow(rowNo++);
                row.createCell(0).setCellValue(x.itemCode());
                row.createCell(1).setCellValue(en && x.itemNameEn() != null && !x.itemNameEn().isBlank() ? x.itemNameEn() : x.itemName());
                row.createCell(2).setCellValue(x.spec() == null ? "" : x.spec());
                row.createCell(3).setCellValue(x.unit() == null ? "" : x.unit());
                int c = 4;
                c = pair(row, c, x.open(), qty, money);
                for (CategoryVO k : r.categories()) c = pair(row, c, x.moves().get(k.key()), qty, money);
                pair(row, c, x.close(), qty, money);
            }
            org.apache.poi.ss.usermodel.Row t = sh.createRow(rowNo);
            t.createCell(0).setCellValue(label.apply("ledger.total"));
            t.getCell(0).setCellStyle(head);
            int c = 4;
            c = totalCell(t, c, r.total().open(), moneyBold);
            for (CategoryVO k : r.categories()) c = totalCell(t, c, r.total().moves().get(k.key()), moneyBold);
            totalCell(t, c, r.total().close(), moneyBold);
            sh.setColumnWidth(0, 12 * 256);
            sh.setColumnWidth(1, 30 * 256);
            sh.setColumnWidth(2, 18 * 256);
            sh.setColumnWidth(3, 6 * 256);
            for (int i = 4; i < col; i++) sh.setColumnWidth(i, 12 * 256);
            sh.createFreezePane(4, 3);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void cell(org.apache.poi.ss.usermodel.Row r, int i, String v, CellStyle s) {
        var c = r.createCell(i);
        c.setCellValue(v);
        c.setCellStyle(s);
    }

    private static int pair(org.apache.poi.ss.usermodel.Row row, int c, Cell v, CellStyle qty, CellStyle money) {
        Cell x = v == null ? Cell.ZERO : v;
        var q = row.createCell(c);
        q.setCellValue(x.qty().doubleValue());
        q.setCellStyle(qty);
        var m = row.createCell(c + 1);
        m.setCellValue(x.cost().doubleValue());
        m.setCellStyle(money);
        return c + 2;
    }

    private static int totalCell(org.apache.poi.ss.usermodel.Row row, int c, Cell v, CellStyle money) {
        var m = row.createCell(c + 1);
        m.setCellValue((v == null ? BigDecimal.ZERO : v.cost()).doubleValue());
        m.setCellStyle(money);
        return c + 2;
    }

    private static Cell round(Cell c) { return new Cell(c.qty().stripTrailingZeros().scale() > 4 ? c.qty().setScale(4, RoundingMode.HALF_UP) : c.qty(),
            c.cost().setScale(2, RoundingMode.HALF_UP)); }
    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
}

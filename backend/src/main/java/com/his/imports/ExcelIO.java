package com.his.imports;

import com.his.common.exception.BizException;
import com.his.imports.ImportColumn.Kind;
import com.his.imports.ImportColumn.Option;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.BiFunction;

/**
 * Excel 模板生成与解析（只支持 .xlsx）。
 * 解析按表头名称找列，列的顺序可以调整，无关的列会被忽略；表头可以是中文、英文或字段名。
 */
public final class ExcelIO {
    public static final int MAX_ROWS = 5000;
    private static final int HEADER_SCAN_ROWS = 10;
    private static final Set<String> YES = Set.of("是", "Y", "YES", "TRUE", "1", "启用");
    private static final Set<String> NO = Set.of("否", "N", "NO", "FALSE", "0", "停用");
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ofPattern("yyyy-M-d"), DateTimeFormatter.ofPattern("yyyy/M/d"),
            DateTimeFormatter.ofPattern("yyyy.M.d"), DateTimeFormatter.ofPattern("yyyyMMdd"));
    private static final List<DateTimeFormatter> DATETIME_FORMATS = List.of(
            DateTimeFormatter.ofPattern("yyyy-M-d H:mm[:ss]"), DateTimeFormatter.ofPattern("yyyy/M/d H:mm[:ss]"));

    private ExcelIO() {}

    /** 单元格级错误：行号（Excel 行号，从 1 开始）、列名、消息键与参数。 */
    public record CellError(int row, String column, String key, Object... args) {}

    public record Parsed(List<ImportRow> rows, List<CellError> errors, Set<Integer> badRows, List<String> ignoredColumns) {}

    // ------------------------------------------------------------------ 模板

    /**
     * 生成模板：数据页（表头、必填标红、批注说明、下拉选项）+ 说明页 + 隐藏的选项页。
     * options：每个 ENUM/DICT 列可选的值（已按语言取好名称）。
     */
    public static byte[] template(ImportType type, Map<String, List<Option>> options, boolean en,
                                  BiFunction<String, Object[], String> msg) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            List<ImportColumn> cols = type.columns();
            Sheet data = wb.createSheet(WorkbookUtil.createSafeSheetName(msg.apply("import.sheet.data", new Object[0])));
            Sheet help = wb.createSheet(WorkbookUtil.createSafeSheetName(msg.apply("import.sheet.help", new Object[0])));
            Sheet lists = wb.createSheet("_lists");
            wb.setSheetHidden(wb.getSheetIndex(lists), true);

            CellStyle reqStyle = headerStyle(wb, IndexedColors.ROSE);
            CellStyle optStyle = headerStyle(wb, IndexedColors.GREY_25_PERCENT);
            CellStyle textFmt = wb.createCellStyle();
            textFmt.setDataFormat(wb.createDataFormat().getFormat("@"));
            CellStyle dateFmt = wb.createCellStyle();
            dateFmt.setDataFormat(wb.createDataFormat().getFormat("yyyy-mm-dd"));
            CellStyle dtFmt = wb.createCellStyle();
            dtFmt.setDataFormat(wb.createDataFormat().getFormat("yyyy-mm-dd hh:mm"));

            Row header = data.createRow(0);
            Drawing<?> drawing = data.createDrawingPatriarch();
            CreationHelper helper = wb.getCreationHelper();
            DataValidationHelper dv = data.getDataValidationHelper();
            int listCol = 0;
            for (int i = 0; i < cols.size(); i++) {
                ImportColumn c = cols.get(i);
                Cell cell = header.createCell(i);
                cell.setCellValue(c.label(en) + (c.starred() ? " *" : ""));
                cell.setCellStyle(c.starred() ? reqStyle : optStyle);
                data.setColumnWidth(i, Math.min(60, Math.max(12, c.label(en).length() * (en ? 1 : 2) + 6)) * 256);
                // 编码类文本列设为文本格式，避免前导零丢失、长数字变成科学计数
                if (c.kind() == Kind.TEXT) data.setDefaultColumnStyle(i, textFmt);
                if (c.kind() == Kind.DATE) data.setDefaultColumnStyle(i, dateFmt);
                if (c.kind() == Kind.DATETIME) data.setDefaultColumnStyle(i, dtFmt);

                String desc = describe(c, options.get(c.key()), en, msg);
                if (!desc.isBlank()) {
                    ClientAnchor a = helper.createClientAnchor();
                    a.setCol1(i); a.setCol2(i + 4); a.setRow1(0); a.setRow2(7);
                    Comment comment = drawing.createCellComment(a);
                    comment.setString(helper.createRichTextString(desc));
                    cell.setCellComment(comment);
                }
                List<String> choices = choices(c, options.get(c.key()), en);
                if (!choices.isEmpty()) {
                    for (int r = 0; r < choices.size(); r++) {
                        Row lr = lists.getRow(r) == null ? lists.createRow(r) : lists.getRow(r);
                        lr.createCell(listCol).setCellValue(choices.get(r));
                    }
                    String colName = org.apache.poi.ss.util.CellReference.convertNumToColString(listCol);
                    String ref = "'_lists'!$" + colName + "$1:$" + colName + "$" + choices.size();
                    DataValidation v = dv.createValidation(dv.createFormulaListConstraint(ref),
                            new CellRangeAddressList(1, MAX_ROWS, i, i));
                    // 也允许直接填编码，所以只提供下拉，不拦截其他输入
                    v.setShowErrorBox(false);
                    data.addValidationData(v);
                    listCol++;
                }
            }
            data.createFreezePane(0, 1);

            writeHelp(wb, help, type, cols, options, en, msg);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static CellStyle headerStyle(Workbook wb, IndexedColors color) {
        CellStyle s = wb.createCellStyle();
        Font f = wb.createFont();
        f.setBold(true);
        s.setFont(f);
        s.setFillForegroundColor(color.getIndex());
        s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        s.setBorderBottom(BorderStyle.THIN);
        s.setAlignment(HorizontalAlignment.CENTER);
        return s;
    }

    private static List<String> choices(ImportColumn c, List<Option> opts, boolean en) {
        if (c.kind() == Kind.BOOL) return en ? List.of("Y", "N") : List.of("是", "否");
        if (opts == null || opts.isEmpty() || opts.size() > 500) return List.of();
        return opts.stream().map(o -> en ? nz(o.en(), o.zh()) : o.zh()).toList();
    }

    private static String format(ImportColumn c, boolean en, BiFunction<String, Object[], String> msg) {
        return msg.apply("import.kind." + c.kind().name(), c.maxLen() > 0 ? new Object[]{c.maxLen()} : new Object[0]);
    }

    private static String describe(ImportColumn c, List<Option> opts, boolean en, BiFunction<String, Object[], String> msg) {
        StringBuilder b = new StringBuilder();
        if (c.hint(en) != null) b.append(c.hint(en)).append('\n');
        b.append(format(c, en, msg));
        if (c.kind() == Kind.TEXT && c.maxLen() > 0) b.append(' ').append(msg.apply("import.maxLen", new Object[]{c.maxLen()}));
        if (opts != null && !opts.isEmpty() && opts.size() <= 30) {
            b.append('\n').append(msg.apply("import.choices", new Object[0])).append(' ');
            b.append(String.join(en ? ", " : "、", opts.stream().map(o -> (en ? nz(o.en(), o.zh()) : o.zh()) + "(" + o.code() + ")").toList()));
        }
        return b.toString();
    }

    private static void writeHelp(Workbook wb, Sheet help, ImportType type, List<ImportColumn> cols,
                                  Map<String, List<Option>> options, boolean en, BiFunction<String, Object[], String> msg) {
        CellStyle bold = wb.createCellStyle();
        Font f = wb.createFont();
        f.setBold(true);
        f.setFontHeightInPoints((short) 13);
        bold.setFont(f);
        CellStyle head = headerStyle(wb, IndexedColors.GREY_25_PERCENT);
        CellStyle wrap = wb.createCellStyle();
        wrap.setWrapText(true);
        wrap.setVerticalAlignment(VerticalAlignment.TOP);

        int r = 0;
        Cell title = help.createRow(r++).createCell(0);
        title.setCellValue(msg.apply("import.help.title", new Object[]{type.name(en)}));
        title.setCellStyle(bold);
        List<String> notes = new ArrayList<>(List.of(
                msg.apply("import.help.general1", new Object[0]),
                msg.apply("import.help.general2", new Object[]{type.maxRows()}),
                msg.apply("import.help.general3", new Object[0])));
        notes.addAll(type.notes(en));
        for (String n : notes) help.createRow(r++).createCell(0).setCellValue("• " + n);
        r++;
        Row h = help.createRow(r++);
        String[] heads = {"import.help.column", "import.help.required", "import.help.format", "import.help.desc", "import.help.choices"};
        for (int i = 0; i < heads.length; i++) {
            Cell c = h.createCell(i);
            c.setCellValue(msg.apply(heads[i], new Object[0]));
            c.setCellStyle(head);
        }
        for (ImportColumn c : cols) {
            Row row = help.createRow(r++);
            row.createCell(0).setCellValue(c.label(en));
            row.createCell(1).setCellValue(c.isRequired() ? msg.apply("import.help.yes", new Object[0]) : c.newOnly() ? msg.apply("import.help.newOnly", new Object[0]) : "");
            String fmt = format(c, en, msg);
            if (c.kind() == Kind.TEXT && c.maxLen() > 0) fmt += " " + msg.apply("import.maxLen", new Object[]{c.maxLen()});
            row.createCell(2).setCellValue(fmt);
            row.createCell(3).setCellValue(nz(c.hint(en), ""));
            List<Option> opts = options.get(c.key());
            String choiceText = opts == null ? (c.kind() == Kind.BOOL ? (en ? "Y / N" : "是 / 否") : "")
                    : String.join("\n", opts.stream().map(o -> o.code() + "  " + (en ? nz(o.en(), o.zh()) : o.zh())).toList());
            Cell cc = row.createCell(4);
            cc.setCellValue(choiceText.length() > 32000 ? choiceText.substring(0, 32000) : choiceText);
            for (int i = 0; i <= 4; i++) row.getCell(i).setCellStyle(wrap);
        }
        help.setColumnWidth(0, 60 * 256);
        help.setColumnWidth(1, 8 * 256);
        help.setColumnWidth(2, 28 * 256);
        help.setColumnWidth(3, 50 * 256);
        help.setColumnWidth(4, 40 * 256);
    }

    // ------------------------------------------------------------------ 解析

    public static Parsed parse(byte[] bytes, List<ImportColumn> cols, Map<String, List<Option>> options, boolean en) {
        return parse(bytes, cols, options, en, MAX_ROWS);
    }

    /** maxRows：该类型每个文件允许的最大行数（ICD 编码库等大字典可以放宽）。 */
    public static Parsed parse(byte[] bytes, List<ImportColumn> cols, Map<String, List<Option>> options, boolean en, int maxRows) {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.ROOT);

            // 表头：前 10 行中与列名匹配最多的一行
            Map<String, ImportColumn> byName = new HashMap<>();
            for (ImportColumn c : cols) {
                byName.put(norm(c.zh()), c);
                byName.put(norm(c.en()), c);
                byName.put(norm(c.key()), c);
            }
            int headerRow = -1, best = 0;
            for (int r = sheet.getFirstRowNum(); r <= Math.min(sheet.getLastRowNum(), sheet.getFirstRowNum() + HEADER_SCAN_ROWS); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                int n = 0;
                for (Cell cell : row) if (byName.containsKey(norm(fmt.formatCellValue(cell)))) n++;
                if (n > best) { best = n; headerRow = r; }
            }
            if (headerRow < 0) throw new BizException("import.noHeader");

            Map<Integer, ImportColumn> colAt = new LinkedHashMap<>();
            List<String> ignored = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Cell cell : sheet.getRow(headerRow)) {
                String text = fmt.formatCellValue(cell).trim();
                if (text.isEmpty()) continue;
                ImportColumn c = byName.get(norm(text));
                if (c == null) { ignored.add(text); continue; }
                if (!seen.add(c.key())) throw new BizException("import.duplicateColumn", text);
                colAt.put(cell.getColumnIndex(), c);
            }
            List<String> missing = cols.stream().filter(c -> c.isRequired() && !seen.contains(c.key())).map(c -> c.label(en)).toList();
            if (!missing.isEmpty()) throw new BizException("import.missingColumns", String.join(en ? ", " : "、", missing));

            List<ImportRow> rows = new ArrayList<>();
            List<CellError> errors = new ArrayList<>();
            Set<Integer> badRows = new HashSet<>();
            for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                Map<String, Object> values = new HashMap<>();
                Set<String> filled = new HashSet<>();
                boolean blank = true;
                int rowNum = r + 1;
                List<CellError> rowErrors = new ArrayList<>();
                for (var e : colAt.entrySet()) {
                    ImportColumn c = e.getValue();
                    Object raw = raw(row.getCell(e.getKey()));
                    if (raw instanceof String s && s.isBlank()) raw = null;
                    if (raw != null) blank = false;
                    try {
                        Object v = convert(c, raw, options.get(c.key()));
                        if (v == null && c.isRequired()) rowErrors.add(new CellError(rowNum, c.label(en), "import.cell.required"));
                        values.put(c.key(), v);
                        if (v != null) filled.add(c.key());
                    } catch (CellProblem p) {
                        rowErrors.add(new CellError(rowNum, c.label(en), p.key, p.args));
                    }
                }
                if (blank) continue;
                if (rows.size() >= maxRows) throw new BizException("import.tooManyRows", maxRows);
                if (!rowErrors.isEmpty()) { errors.addAll(rowErrors); badRows.add(rowNum); }
                rows.add(new ImportRow(rowNum, values, Set.copyOf(filled)));
            }
            if (rows.isEmpty()) throw new BizException("import.empty");
            return new Parsed(rows, errors, badRows, ignored);
        } catch (IOException | RuntimeException e) {
            if (e instanceof BizException be) throw be;
            throw new BizException("import.badFile");
        }
    }

    /** 表头比较：去掉空白、星号，忽略大小写。 */
    static String norm(String s) {
        return s == null ? "" : s.replaceAll("[\\s*＊]", "").toLowerCase(Locale.ROOT);
    }

    private static Object raw(Cell cell) {
        if (cell == null) return null;
        CellType t = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return switch (t) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> DateUtil.isCellDateFormatted(cell) ? cell.getLocalDateTimeCellValue() : (Object) cell.getNumericCellValue();
            case BOOLEAN -> cell.getBooleanCellValue();
            default -> null;
        };
    }

    private static final class CellProblem extends RuntimeException {
        final String key;
        final transient Object[] args;
        CellProblem(String key, Object... args) { super(key, null, false, false); this.key = key; this.args = args; }
    }

    static Object convert(ImportColumn c, Object raw, List<Option> opts) {
        if (raw == null) return null;
        return switch (c.kind()) {
            case TEXT -> {
                String s = raw instanceof Double d ? plain(d) : raw instanceof LocalDateTime dt ? dt.toLocalDate().toString() : String.valueOf(raw).trim();
                if (c.maxLen() > 0 && s.length() > c.maxLen()) throw new CellProblem("import.cell.tooLong", c.maxLen());
                yield s;
            }
            case INT -> {
                BigDecimal d = toDecimal(raw);
                if (d == null || d.stripTrailingZeros().scale() > 0) throw new CellProblem("import.cell.int");
                try { yield d.intValueExact(); } catch (ArithmeticException e) { throw new CellProblem("import.cell.int"); }
            }
            case DECIMAL -> {
                BigDecimal d = toDecimal(raw);
                if (d == null) throw new CellProblem("import.cell.decimal");
                yield d;
            }
            case DATE -> {
                if (raw instanceof LocalDateTime dt) yield dt.toLocalDate();
                LocalDate d = parseDate(String.valueOf(raw instanceof Double x ? plain(x) : raw));
                if (d == null) throw new CellProblem("import.cell.date");
                yield d;
            }
            case DATETIME -> {
                if (raw instanceof LocalDateTime dt) yield dt;
                String s = String.valueOf(raw instanceof Double x ? plain(x) : raw);
                LocalDateTime dt = parseDateTime(s);
                if (dt == null) {
                    LocalDate d = parseDate(s);
                    if (d == null) throw new CellProblem("import.cell.datetime");
                    dt = d.atTime(LocalTime.MIDNIGHT);
                }
                yield dt;
            }
            case BOOL -> {
                if (raw instanceof Boolean b) yield b ? 1 : 0;
                String s = (raw instanceof Double d ? plain(d) : String.valueOf(raw)).trim().toUpperCase(Locale.ROOT);
                if (YES.contains(s)) yield 1;
                if (NO.contains(s)) yield 0;
                throw new CellProblem("import.cell.bool");
            }
            case ENUM, DICT -> {
                String s = raw instanceof Double d ? plain(d) : String.valueOf(raw).trim();
                if (opts != null) {
                    for (Option o : opts) {
                        if (o.code().equalsIgnoreCase(s) || s.equals(o.zh()) || (o.en() != null && o.en().equalsIgnoreCase(s))) yield o.code();
                    }
                }
                throw new CellProblem("import.cell.option", s);
            }
        };
    }

    private static String plain(double d) {
        return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
    }

    private static BigDecimal toDecimal(Object raw) {
        if (raw instanceof Double d) return d.isNaN() || d.isInfinite() ? null : new BigDecimal(plain(d));
        if (raw instanceof String s) {
            try { return new BigDecimal(s.replace(",", "").trim()); } catch (NumberFormatException e) { return null; }
        }
        return null;
    }

    private static LocalDate parseDate(String s) {
        for (DateTimeFormatter f : DATE_FORMATS) {
            try { return LocalDate.parse(s.trim(), f); } catch (DateTimeParseException ignored) { /* 尝试下一种 */ }
        }
        return null;
    }

    private static LocalDateTime parseDateTime(String s) {
        for (DateTimeFormatter f : DATETIME_FORMATS) {
            try { return LocalDateTime.parse(s.trim(), f); } catch (DateTimeParseException ignored) { /* 尝试下一种 */ }
        }
        return null;
    }

    private static String nz(String a, String b) { return a == null || a.isBlank() ? b : a; }
}

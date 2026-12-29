package com.his.imports;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.i18n.Messages;
import com.his.common.tx.DryRun;
import com.his.dict.DictService;
import com.his.imports.ImportColumn.Kind;
import com.his.imports.ImportColumn.Option;
import com.his.security.CurrentUser;
import com.his.system.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 批量导入：先"校验"（在事务中逐行真实执行后整体回滚），全部通过后再"导入"（同一文件重新执行并提交）。
 * 每行使用保存点，某行失败不影响其余行继续校验；导入是全有或全无。
 */
@Slf4j
@Service
public class ImportService {
    public static final int MAX_FILE_BYTES = 5 * 1024 * 1024;
    private static final int MAX_ERRORS = 1000;

    private final Map<String, ImportType> types;
    private final DictService dict;
    private final Messages messages;
    private final ImportBatch.ImportBatchMapper batches;
    private final UserService users;
    private final TransactionTemplate outerTx;
    private final TransactionTemplate rowTx;

    public ImportService(List<ImportType> all, DictService dict, Messages messages, ImportBatch.ImportBatchMapper batches,
                         UserService users, PlatformTransactionManager tm) {
        this.types = all.stream().collect(Collectors.toMap(ImportType::code, Function.identity()));
        this.dict = dict; this.messages = messages; this.batches = batches; this.users = users;
        this.outerTx = new TransactionTemplate(tm);
        this.outerTx.setTimeout(600);
        this.rowTx = new TransactionTemplate(tm);
        this.rowTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    public record TypeVO(String code, String group, String name, List<ImportColumn> columns, List<String> notes) {}
    public record RowError(int row, String column, String message) {}
    public record Result(String type, int total, int created, int updated, int errorRows, List<RowError> errors,
                         boolean committed, List<String> ignoredColumns) {}
    public record BatchVO(Long id, String typeCode, String typeName, String fileName, int totalRows, int createdRows,
                          int updatedRows, String createdByName, LocalDateTime createdAt) {}

    private static boolean en() { return "en".equals(LocaleContextHolder.getLocale().getLanguage()); }

    /** 当前用户可导入的类型。 */
    public List<TypeVO> types(String group) {
        boolean en = en();
        return types.values().stream()
                .filter(t -> group == null || group.isBlank() || t.group().equals(group))
                .filter(t -> CurrentUser.get().has(t.permission()))
                .sorted(Comparator.comparingInt(ImportType::sortNo))
                .map(t -> new TypeVO(t.code(), t.group(), t.name(en), t.columns(), t.notes(en))).toList();
    }

    private ImportType require(String code) {
        ImportType t = types.get(code);
        if (t == null) throw BizException.notFound("importType");
        if (!CurrentUser.get().has(t.permission())) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        return t;
    }

    public String fileName(String code) {
        ImportType t = require(code);
        return t.name(en()) + (en() ? " Import Template.xlsx" : "导入模板.xlsx");
    }

    public byte[] template(String code) {
        ImportType t = require(code);
        boolean en = en();
        return ExcelIO.template(t, options(t), en, messages::get);
    }

    /** ENUM 用列定义里的选项，DICT 取字典启用项。 */
    private Map<String, List<Option>> options(ImportType t) {
        Map<String, List<Option>> m = new HashMap<>();
        for (ImportColumn c : t.columns()) {
            if (c.kind() == Kind.ENUM) m.put(c.key(), c.options());
            if (c.kind() == Kind.DICT) m.put(c.key(), dict.items(c.dictType(), true).stream()
                    .map(i -> new Option(i.getItemCode(), i.getName(), i.getNameEn())).toList());
        }
        return m;
    }

    public Result run(String code, String fileName, byte[] bytes, boolean commit) {
        ImportType t = require(code);
        if (fileName == null || !fileName.toLowerCase(Locale.ROOT).endsWith(".xlsx")) throw new BizException("import.onlyXlsx");
        if (bytes == null || bytes.length == 0) throw new BizException("import.empty");
        if (bytes.length > MAX_FILE_BYTES) throw new BizException("import.fileTooLarge", MAX_FILE_BYTES / 1024 / 1024);
        boolean en = en();
        ExcelIO.Parsed parsed = ExcelIO.parse(bytes, t.columns(), options(t), en, t.maxRows());

        List<RowError> errors = new ArrayList<>();
        Set<Integer> badRows = new HashSet<>(parsed.badRows());
        for (ExcelIO.CellError e : parsed.errors()) addError(errors, new RowError(e.row(), e.column(), messages.get(e.key(), e.args())));
        Map<String, String> labels = t.columns().stream().collect(Collectors.toMap(ImportColumn::key, c -> c.label(en)));
        int[] counts = new int[2];

        DryRun.run(!commit, () -> outerTx.execute(status -> {
            Map<String, Object> state = new HashMap<>();
            for (ImportRow row : parsed.rows()) {
                if (badRows.contains(row.rowNum())) continue;
                try {
                    ImportType.Outcome o = rowTx.execute(s -> t.apply(row, state));
                    counts[o == ImportType.Outcome.CREATED ? 0 : 1]++;
                } catch (BizException e) {
                    badRows.add(row.rowNum());
                    addError(errors, toError(row.rowNum(), e, labels));
                } catch (DataAccessException e) {
                    badRows.add(row.rowNum());
                    log.warn("Import {} row {} rejected by database: {}", code, row.rowNum(), e.getMostSpecificCause().getClass().getSimpleName());
                    addError(errors, new RowError(row.rowNum(), null, messages.get("import.dbError")));
                } catch (RuntimeException e) {
                    badRows.add(row.rowNum());
                    log.error("Import {} row {} failed", code, row.rowNum(), e);
                    addError(errors, new RowError(row.rowNum(), null, messages.get("import.rowFailed")));
                }
            }
            if (!commit || !badRows.isEmpty()) {
                status.setRollbackOnly();
            } else {
                ImportBatch b = new ImportBatch();
                b.setTypeCode(code);
                b.setFileName(fileName.length() > 200 ? fileName.substring(0, 200) : fileName);
                b.setTotalRows(parsed.rows().size());
                b.setCreatedRows(counts[0]);
                b.setUpdatedRows(counts[1]);
                batches.insert(b);
            }
            return null;
        }));
        errors.sort(Comparator.comparingInt(RowError::row));
        boolean committed = commit && badRows.isEmpty();
        return new Result(code, parsed.rows().size(), counts[0], counts[1], badRows.size(), errors, committed, parsed.ignoredColumns());
    }

    private static void addError(List<RowError> errors, RowError e) {
        if (errors.size() < MAX_ERRORS) errors.add(e);
    }

    /** "输入有误：字段" 类错误翻译成列名。 */
    private RowError toError(int row, BizException e, Map<String, String> labels) {
        Object[] args = e.getArgs();
        if ("error.validation".equals(e.getMessageKey()) && args != null && args.length > 0 && labels.containsKey(String.valueOf(args[0]))) {
            String label = labels.get(String.valueOf(args[0]));
            return new RowError(row, label, messages.get("error.validation", label));
        }
        if ("import.requiredForNew".equals(e.getMessageKey()) && args != null && args.length > 0) {
            String cols = Arrays.stream(String.valueOf(args[0]).split(",")).map(k -> labels.getOrDefault(k, k))
                    .collect(Collectors.joining(en() ? ", " : "、"));
            return new RowError(row, cols, messages.get("import.cell.requiredForNew"));
        }
        return new RowError(row, null, messages.get(e.getMessageKey(), args));
    }

    public PageResult<BatchVO> batches(PageQuery q, String group) {
        boolean en = en();
        List<String> codes = types.values().stream()
                .filter(t -> group == null || group.isBlank() || t.group().equals(group))
                .filter(t -> CurrentUser.get().has(t.permission())).map(ImportType::code).toList();
        if (codes.isEmpty()) return PageResult.<ImportBatch, BatchVO>of(q.toPage(), b -> null);
        Page<ImportBatch> page = batches.selectPage(q.toPage(), new LambdaQueryWrapper<ImportBatch>()
                .in(ImportBatch::getTypeCode, codes).orderByDesc(ImportBatch::getCreatedAt));
        Map<Long, String> names = users.displayNames(page.getRecords().stream().map(ImportBatch::getCreatedBy).filter(Objects::nonNull).toList());
        return PageResult.of(page, b -> new BatchVO(b.getId(), b.getTypeCode(), types.get(b.getTypeCode()).name(en), b.getFileName(),
                b.getTotalRows(), b.getCreatedRows(), b.getUpdatedRows(), names.get(b.getCreatedBy()), b.getCreatedAt()));
    }
}

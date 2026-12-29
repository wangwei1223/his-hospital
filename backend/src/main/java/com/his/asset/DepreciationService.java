package com.his.asset;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.asset.AssetEntities.Asset;
import com.his.asset.AssetEntities.Category;
import com.his.asset.AssetEntities.Dep;
import com.his.asset.AssetEntities.DepLog;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * 平均年限法按月计提：可折旧额 = 原值 ×（1 − 残值率），月折旧额 = 可折旧额 ÷ 使用月数（最后一个月补足尾差）。
 * 当月启用次月开始提；当月报废当月照提（报废审批时补提到当月）；提足后不再提。
 * 每台从“最近已提期间（或启用月）”的下一个月补提到计提期间，所以漏提的月份会一并补上。
 * 折旧计入当前使用科室，未领用的计入设备管理部门。
 */
@Service
public class DepreciationService {
    private final AssetMappers.AssetMapper assets;
    private final AssetMappers.DepMapper deps;
    private final AssetMappers.DepLogMapper logs;
    private final AssetMappers.CategoryMapper categories;
    private final AssetAccess access;

    public DepreciationService(AssetMappers.AssetMapper assets, AssetMappers.DepMapper deps, AssetMappers.DepLogMapper logs,
                               AssetMappers.CategoryMapper categories, AssetAccess access) {
        this.assets = assets; this.deps = deps; this.logs = logs; this.categories = categories; this.access = access;
    }

    public record RunResult(String period, int assetCount, int rowCount, BigDecimal amount) {}
    public record PeriodVO(String period, long assetCount, BigDecimal amount, String lastAction, String operatorName, java.time.LocalDateTime at) {}
    public record SumRow(Long deptId, String deptName, Long categoryId, String categoryName, long count, BigDecimal amount) {}
    public record Summary(String period, List<SumRow> byDept, List<SumRow> byCategory, long count, BigDecimal amount, boolean latest, boolean canRun) {}
    public record DetailRow(Long id, String period, Long assetId, String assetNo, String assetName, String categoryName, Long deptId, String deptName,
                            BigDecimal originalValue, BigDecimal amount, BigDecimal accAfter, BigDecimal netAfter, int monthNo, int lifeMonths) {}
    /** 供成本核算（1F）使用：某期各科室的设备折旧。 */
    public record DeptAmount(Long deptId, BigDecimal amount) {}

    // ================================================================ 计算

    static String ym(LocalDate d) { return YearMonth.from(d).toString(); }
    static String next(String period) { return YearMonth.parse(period).plusMonths(1).toString(); }
    static String currentPeriod() { return YearMonth.now().toString(); }

    static String checkPeriod(String period) {
        try {
            if (period == null || !period.matches("\\d{4}-\\d{2}")) throw new DateTimeParseException("", "", 0);
            return YearMonth.parse(period).toString();
        } catch (DateTimeParseException e) {
            throw new BizException("asset.badPeriod");
        }
    }

    static BigDecimal depreciable(Asset a) {
        return a.getOriginalValue().multiply(BigDecimal.ONE.subtract(a.getResidualRate())).setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal monthly(Asset a) {
        return depreciable(a).divide(BigDecimal.valueOf(a.getLifeMonths()), 2, RoundingMode.HALF_UP);
    }

    /** 第一个可计提期间之前的那个期间：最近已提期间，没有则为启用月。 */
    static String basePeriod(Asset a) {
        String start = ym(a.getStartDate());
        return a.getLastDepPeriod() != null && a.getLastDepPeriod().compareTo(start) > 0 ? a.getLastDepPeriod() : start;
    }

    static boolean fullyDepreciated(Asset a) {
        return a.getDepMonths() >= a.getLifeMonths() || a.getAccDep().compareTo(depreciable(a)) >= 0;
    }

    /** 把一台设备补提到 upTo（含）。返回新增的明细行；调用方负责保存设备（acc_dep / dep_months / last_dep_period 已更新在对象上）。 */
    List<Dep> catchUp(Asset a, String upTo, Long manageDeptId) {
        List<Dep> out = new ArrayList<>();
        String limit = upTo;
        if (a.getScrapDate() != null && ym(a.getScrapDate()).compareTo(limit) < 0) limit = ym(a.getScrapDate());
        BigDecimal total = depreciable(a), base = monthly(a);
        for (String p = next(basePeriod(a)); p.compareTo(limit) <= 0; p = next(p)) {
            if (fullyDepreciated(a)) break;
            BigDecimal left = total.subtract(a.getAccDep());
            BigDecimal amt = a.getDepMonths() + 1 >= a.getLifeMonths() ? left : base.min(left);
            if (amt.signum() <= 0) break;
            a.setAccDep(a.getAccDep().add(amt));
            a.setDepMonths(a.getDepMonths() + 1);
            a.setLastDepPeriod(p);
            Dep d = new Dep();
            d.setPeriod(p);
            d.setAssetId(a.getId());
            d.setCategoryId(a.getCategoryId());
            d.setDeptId(a.getUseDeptId() != null ? a.getUseDeptId() : manageDeptId);
            d.setAmount(amt);
            d.setAccAfter(a.getAccDep());
            d.setNetAfter(a.getOriginalValue().subtract(a.getAccDep()));
            d.setMonthNo(a.getDepMonths());
            deps.insert(d);
            out.add(d);
        }
        return out;
    }

    /** 报废审批时补提到当月（当月报废当月照提）。 */
    List<Dep> catchUpForScrap(Asset a) { return catchUp(a, currentPeriod(), access.manageDeptId()); }

    // ================================================================ 计提 / 撤销

    /** 计提到 period（含）：所有未报废、未提足的设备补提到该期间。可以重复执行（只补未提的）。 */
    @Transactional
    public RunResult run(String period) {
        String p = checkPeriod(period);
        if (p.compareTo(currentPeriod()) > 0) throw new BizException("asset.futurePeriod", p);
        Long manage = access.manageDeptId();
        List<Asset> list = assets.selectList(new LambdaQueryWrapper<Asset>().ne(Asset::getStatus, Asset.SCRAPPED)
                .lt(Asset::getStartDate, YearMonth.parse(p).atDay(1)));
        int assetCount = 0, rows = 0;
        BigDecimal amount = BigDecimal.ZERO;
        for (Asset a : list) {
            if (fullyDepreciated(a) || basePeriod(a).compareTo(p) >= 0) continue;
            List<Dep> made = catchUp(a, p, manage);
            if (made.isEmpty()) continue;
            if (assets.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
            assetCount++;
            rows += made.size();
            for (Dep d : made) amount = amount.add(d.getAmount());
        }
        log(p, "RUN", assetCount, amount);
        return new RunResult(p, assetCount, rows, amount);
    }

    /** 撤销最近一期（只能撤销所有明细中最新的期间）；已报废设备的折旧已随报废定案，保留不撤。 */
    @Transactional
    public RunResult undo(String period) {
        String p = checkPeriod(period);
        String latest = deps.latestPeriod();
        if (latest == null || !latest.equals(p)) throw new BizException("asset.undoLatestOnly", latest == null ? "-" : latest);
        List<Dep> rows = deps.selectList(new LambdaQueryWrapper<Dep>().eq(Dep::getPeriod, p));
        int n = 0;
        BigDecimal amount = BigDecimal.ZERO;
        for (Dep d : rows) {
            Asset a = assets.selectById(d.getAssetId());
            if (a == null || Asset.SCRAPPED.equals(a.getStatus())) continue;
            a.setAccDep(a.getAccDep().subtract(d.getAmount()));
            a.setDepMonths(a.getDepMonths() - 1);
            String prev = deps.previousOf(a.getId(), p);
            a.setLastDepPeriod(prev != null ? prev : a.getInitDepPeriod());
            if (assets.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
            deps.purge(d.getId());
            n++;
            amount = amount.add(d.getAmount());
        }
        if (n == 0) throw new BizException("asset.nothingToUndo", p);
        log(p, "UNDO", n, amount);
        return new RunResult(p, n, n, amount);
    }

    private void log(String period, String action, int count, BigDecimal amount) {
        DepLog l = new DepLog();
        l.setPeriod(period);
        l.setAction(action);
        l.setAssetCount(count);
        l.setAmount(amount);
        l.setOperatorName(CurrentUser.get().displayName());
        logs.insert(l);
    }

    // ================================================================ 查询

    /** 最近 24 个有折旧的期间，带最近一次操作。 */
    public List<PeriodVO> periods() {
        List<PeriodVO> out = new ArrayList<>();
        for (AssetMappers.DepMapper.PeriodSum s : deps.periods()) {
            DepLog l = logs.selectOne(new LambdaQueryWrapper<DepLog>().eq(DepLog::getPeriod, s.period()).orderByDesc(DepLog::getCreatedAt).last("LIMIT 1"));
            out.add(new PeriodVO(s.period(), s.count(), s.amount(), l == null ? null : l.getAction(), l == null ? null : l.getOperatorName(),
                    l == null ? null : l.getCreatedAt()));
        }
        return out;
    }

    public List<DepLog> logs(String period) {
        return logs.selectList(new LambdaQueryWrapper<DepLog>().eq(period != null && !period.isBlank(), DepLog::getPeriod, period)
                .orderByDesc(DepLog::getCreatedAt).last("LIMIT 50"));
    }

    public Summary summary(String period) {
        String p = checkPeriod(period);
        Map<Long, String> cats = categoryNames();
        Map<Long, long[]> dc = new LinkedHashMap<>(), cc = new LinkedHashMap<>();
        Map<Long, BigDecimal> da = new HashMap<>(), ca = new HashMap<>();
        long count = 0;
        BigDecimal total = BigDecimal.ZERO;
        for (AssetMappers.DepMapper.Sum s : deps.sumByPeriod(p)) {
            Long dk = s.deptId() == null ? -1L : s.deptId();
            dc.computeIfAbsent(dk, k -> new long[1])[0] += s.count();
            da.merge(dk, s.amount(), BigDecimal::add);
            cc.computeIfAbsent(s.categoryId(), k -> new long[1])[0] += s.count();
            ca.merge(s.categoryId(), s.amount(), BigDecimal::add);
            count += s.count();
            total = total.add(s.amount());
        }
        List<SumRow> byDept = dc.entrySet().stream().map(e -> new SumRow(e.getKey() < 0 ? null : e.getKey(),
                e.getKey() < 0 ? null : access.deptLabel(e.getKey()), null, null, e.getValue()[0], da.get(e.getKey())))
                .sorted(Comparator.comparing(SumRow::amount).reversed()).toList();
        List<SumRow> byCat = cc.entrySet().stream().map(e -> new SumRow(null, null, e.getKey(), cats.get(e.getKey()), e.getValue()[0], ca.get(e.getKey())))
                .sorted(Comparator.comparing(SumRow::amount).reversed()).toList();
        String latest = deps.latestPeriod();
        return new Summary(p, byDept, byCat, count, total, p.equals(latest), p.compareTo(currentPeriod()) <= 0);
    }

    private LambdaQueryWrapper<Dep> detailWhere(String p, Long deptId, Long categoryId) {
        return new LambdaQueryWrapper<Dep>().eq(Dep::getPeriod, p).eq(deptId != null, Dep::getDeptId, deptId)
                .eq(categoryId != null, Dep::getCategoryId, categoryId).orderByDesc(Dep::getAmount).orderByAsc(Dep::getId);
    }

    public PageResult<DetailRow> details(PageQuery q, String period, Long deptId, Long categoryId) {
        var page = deps.selectPage(q.toPage(), detailWhere(checkPeriod(period), deptId, categoryId));
        return PageResult.of(page, toRows(page.getRecords()));
    }

    /** 导出用：某期全部明细。 */
    public List<DetailRow> detailsAll(String period, Long deptId, Long categoryId) {
        return toRows(deps.selectList(detailWhere(checkPeriod(period), deptId, categoryId)));
    }

    private List<DetailRow> toRows(List<Dep> list) {
        Map<Long, Asset> am = new HashMap<>();
        List<Long> ids = list.stream().map(Dep::getAssetId).distinct().toList();
        if (!ids.isEmpty()) assets.selectByIds(ids).forEach(a -> am.put(a.getId(), a));
        Map<Long, String> cats = categoryNames();
        return list.stream().map(d -> {
            Asset a = am.get(d.getAssetId());
            return new DetailRow(d.getId(), d.getPeriod(), d.getAssetId(), a == null ? null : a.getAssetNo(), a == null ? null : AssetService.label(a),
                    cats.get(d.getCategoryId()), d.getDeptId(), access.deptLabel(d.getDeptId()), a == null ? null : a.getOriginalValue(), d.getAmount(),
                    d.getAccAfter(), d.getNetAfter(), d.getMonthNo(), a == null ? 0 : a.getLifeMonths());
        }).toList();
    }

    /** 某台设备的折旧明细（最近 120 期）。 */
    public List<Dep> ofAsset(Long assetId) {
        return deps.selectList(new LambdaQueryWrapper<Dep>().eq(Dep::getAssetId, assetId).orderByDesc(Dep::getPeriod).last("LIMIT 120"));
    }

    /** 供成本核算（1F）：某期各科室折旧合计。 */
    public List<DeptAmount> byDept(String period) {
        Map<Long, BigDecimal> m = new LinkedHashMap<>();
        for (AssetMappers.DepMapper.Sum s : deps.sumByPeriod(checkPeriod(period))) m.merge(s.deptId(), s.amount(), BigDecimal::add);
        return m.entrySet().stream().map(e -> new DeptAmount(e.getKey(), e.getValue())).toList();
    }

    Map<Long, String> categoryNames() {
        Map<Long, String> m = new HashMap<>();
        boolean en = AssetAccess.en();
        for (Category c : categories.selectList(null))
            m.put(c.getId(), en && c.getNameEn() != null && !c.getNameEn().isBlank() ? c.getNameEn() : c.getName());
        return m;
    }
}

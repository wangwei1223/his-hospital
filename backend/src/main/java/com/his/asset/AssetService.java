package com.his.asset;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.his.asset.AssetEntities.Asset;
import com.his.asset.AssetEntities.Category;
import com.his.asset.AssetEntities.Dep;
import com.his.asset.AssetEntities.Move;
import com.his.asset.AssetEntities.Repair;
import com.his.asset.AssetEntities.Scrap;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/** 设备卡片（台账）：类别、建卡（可一次建多台）、修改、领用 / 调拨 / 退回，以及期初导入。 */
@Service
public class AssetService {
    static final int MAX_COPIES = 50;
    private final AssetMappers.AssetMapper assets;
    private final AssetMappers.CategoryMapper categories;
    private final AssetMappers.MoveMapper moves;
    private final AssetMappers.RepairMapper repairs;
    private final AssetMappers.ScrapMapper scraps;
    private final DepreciationService dep;
    private final AssetAccess access;
    private final SeqService seq;

    public AssetService(AssetMappers.AssetMapper assets, AssetMappers.CategoryMapper categories, AssetMappers.MoveMapper moves,
                        AssetMappers.RepairMapper repairs, AssetMappers.ScrapMapper scraps, DepreciationService dep, AssetAccess access, SeqService seq) {
        this.assets = assets; this.categories = categories; this.moves = moves; this.repairs = repairs; this.scraps = scraps; this.dep = dep;
        this.access = access; this.seq = seq;
    }

    public record CategoryForm(String code, String name, String nameEn, Integer lifeYears, BigDecimal residualRate, Integer sortNo, Integer status, String remark) {}
    public record CategoryVO(Long id, String code, String name, String nameEn, Integer lifeYears, BigDecimal residualRate, Integer sortNo, Integer status,
                             String remark, long assetCount) {}
    public record CardForm(String name, String nameEn, Long categoryId, String model, String brand, String serialNo, String supplierName,
                           LocalDate purchaseDate, LocalDate startDate, String invoiceNo, LocalDate warrantyUntil, BigDecimal originalValue,
                           BigDecimal residualRate, Integer lifeMonths, Long useDeptId, String keeper, String location, String remark, Integer copies) {}
    public record MoveForm(Long deptId, String keeper, String location, LocalDate moveDate, String remark) {}
    public record CardVO(Long id, String assetNo, String name, String nameEn, Long categoryId, String categoryName, String model, String brand,
                         String serialNo, String supplierName, LocalDate purchaseDate, LocalDate startDate, String invoiceNo, LocalDate warrantyUntil,
                         BigDecimal originalValue, BigDecimal residualRate, Integer lifeMonths, BigDecimal monthlyDep, BigDecimal accDep,
                         BigDecimal netValue, Integer depMonths, String lastDepPeriod, BigDecimal initDepAmount, Integer initDepMonths,
                         String initDepPeriod, String status, Long useDeptId, String useDeptName, String keeper, String location,
                         boolean repairing, boolean scrapPending, boolean warrantyValid, boolean financeLocked, LocalDate scrapDate,
                         BigDecimal scrapNetValue, String remark, java.time.LocalDateTime createdAt, Integer version) {}
    public record Totals(long count, BigDecimal originalValue, BigDecimal accDep, BigDecimal netValue) {}
    public record CardPage(PageResult<CardVO> page, Totals totals) {}
    public record MoveVO(Long id, String moveType, Long fromDeptId, String fromDeptName, Long toDeptId, String toDeptName, String fromKeeper,
                         String toKeeper, LocalDate moveDate, String remark, String operatorName, java.time.LocalDateTime createdAt) {}
    public record CardDetail(CardVO card, List<MoveVO> moves, List<RepairService.RepairVO> repairs, List<ScrapService.ScrapVO> scraps, List<Dep> deps,
                             BigDecimal repairCost) {}

    static String label(Asset a) { return AssetAccess.en() && a.getNameEn() != null && !a.getNameEn().isBlank() ? a.getNameEn() : a.getName(); }

    // ================================================================ 类别

    public List<CategoryVO> categories(boolean activeOnly) {
        Map<Long, Long> counts = new HashMap<>();
        for (Map<String, Object> m : assets.selectMaps(new QueryWrapper<Asset>().select("category_id AS cid", "COUNT(*) AS n")
                .ne("status", Asset.SCRAPPED).groupBy("category_id")))
            counts.put(((Number) m.get("cid")).longValue(), ((Number) m.get("n")).longValue());
        return categories.selectList(new LambdaQueryWrapper<Category>().eq(activeOnly, Category::getStatus, 1).orderByAsc(Category::getSortNo)
                .orderByAsc(Category::getCode)).stream().map(c -> new CategoryVO(c.getId(), c.getCode(), c.getName(), c.getNameEn(), c.getLifeYears(),
                c.getResidualRate(), c.getSortNo(), c.getStatus(), c.getRemark(), counts.getOrDefault(c.getId(), 0L))).toList();
    }

    Category category(Long id) {
        Category c = id == null ? null : categories.selectById(id);
        if (c == null) throw BizException.notFound("assetCategory");
        return c;
    }

    Category categoryByCode(String code) {
        Category c = code == null ? null : categories.selectOne(new LambdaQueryWrapper<Category>().eq(Category::getCode, code.trim()));
        if (c == null) throw new BizException("asset.categoryNotFound", String.valueOf(code));
        return c;
    }

    @Transactional
    public CategoryVO saveCategory(Long id, CategoryForm f) {
        Category c = id == null ? new Category() : category(id);
        String code = AssetAccess.trim(f.code(), 16), name = AssetAccess.trim(f.name(), 50);
        if (code == null || name == null) throw new BizException("asset.categoryRequired");
        if (f.lifeYears() == null || f.lifeYears() < 1 || f.lifeYears() > 50) throw new BizException("asset.lifeYearsRange");
        BigDecimal r = f.residualRate() == null ? new BigDecimal("0.05") : f.residualRate();
        checkRate(r);
        Category dup = categories.selectOne(new LambdaQueryWrapper<Category>().eq(Category::getCode, code));
        if (dup != null && !dup.getId().equals(id)) throw new BizException("asset.categoryDuplicate", code);
        c.setCode(code);
        c.setName(name);
        c.setNameEn(AssetAccess.trim(f.nameEn(), 100));
        c.setLifeYears(f.lifeYears());
        c.setResidualRate(r);
        c.setSortNo(f.sortNo() == null ? 0 : f.sortNo());
        c.setStatus(f.status() == null ? 1 : (f.status() == 0 ? 0 : 1));
        c.setRemark(AssetAccess.trim(f.remark(), 200));
        if (id == null) categories.insert(c);
        else if (categories.updateById(c) != 1) throw new BizException("error.concurrentUpdate");
        return categories(false).stream().filter(x -> x.id().equals(c.getId())).findFirst().orElseThrow();
    }

    static void checkRate(BigDecimal r) {
        if (r.signum() < 0 || r.compareTo(new BigDecimal("0.5")) > 0 || r.stripTrailingZeros().scale() > 4) throw new BizException("asset.residualRange");
    }

    // ================================================================ 卡片查询

    Asset load(Long id) {
        Asset a = id == null ? null : assets.selectById(id);
        if (a == null) throw BizException.notFound("asset");
        return a;
    }

    private QueryWrapper<Asset> filter(String keyword, Long categoryId, String status, Long deptId, String flag, Collection<Long> deptIn) {
        QueryWrapper<Asset> w = new QueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            w.and(x -> x.likeRight("asset_no", k).or().like("name", k).or().like("name_en", k).or().likeRight("serial_no", k).or().like("model", k));
        }
        w.eq(categoryId != null, "category_id", categoryId);
        if (status != null && !status.isBlank()) w.in("status", Arrays.asList(status.split(",")));
        else w.ne("status", Asset.SCRAPPED);
        if (deptId != null && deptId == 0) w.isNull("use_dept_id");
        else w.eq(deptId != null, "use_dept_id", deptId);
        if (deptIn != null) {
            if (deptIn.isEmpty()) w.apply("1 = 0");
            else w.in("use_dept_id", deptIn);
        }
        if ("REPAIRING".equals(flag)) w.eq("repairing", 1);
        if ("SCRAP_PENDING".equals(flag)) w.eq("scrap_pending", 1);
        if ("WARRANTY".equals(flag)) w.ge("warranty_until", LocalDate.now());
        if ("FULL".equals(flag)) w.apply("dep_months >= life_months");
        return w;
    }

    /** 设备科一侧台账。deptId = 0 表示未领用（在库）。 */
    public CardPage page(PageQuery q, String keyword, Long categoryId, String status, Long deptId, String flag) {
        return page(q, () -> filter(keyword, categoryId, status, deptId, flag, null));
    }

    /** 科室一侧：本科室在用 / 已报废的设备。 */
    public CardPage deptPage(PageQuery q, Long deptId, String keyword, String status) {
        access.requireMine(deptId);
        return page(q, () -> filter(keyword, null, status, deptId, null, null));
    }

    private CardPage page(PageQuery q, java.util.function.Supplier<QueryWrapper<Asset>> where) {
        QueryWrapper<Asset> tw = where.get(), w = where.get();
        tw.select("COUNT(*) AS n", "COALESCE(SUM(original_value), 0) AS ov", "COALESCE(SUM(acc_dep), 0) AS ad");
        Map<String, Object> t = assets.selectMaps(tw).stream().findFirst().orElse(Map.of());
        BigDecimal ov = dec(t.get("ov")), ad = dec(t.get("ad"));
        Totals totals = new Totals(t.get("n") == null ? 0 : ((Number) t.get("n")).longValue(), ov, ad, ov.subtract(ad));
        w.orderByDesc("created_at").orderByDesc("asset_no");
        Map<Long, String> cats = dep.categoryNames();
        return new CardPage(PageResult.of(assets.selectPage(q.toPage(), w), a -> toVO(a, cats)), totals);
    }

    static BigDecimal dec(Object o) { return o == null ? BigDecimal.ZERO : new BigDecimal(o.toString()); }

    /** 导出用：符合条件的全部卡片（最多 5000 台）。 */
    public List<CardVO> listAll(String keyword, Long categoryId, String status, Long deptId, String flag) {
        QueryWrapper<Asset> w = filter(keyword, categoryId, status, deptId, flag, null);
        w.orderByAsc("asset_no").last("LIMIT 5000");
        Map<Long, String> cats = dep.categoryNames();
        return assets.selectList(w).stream().map(a -> toVO(a, cats)).toList();
    }

    public CardDetail detail(Long id, boolean deptSide) {
        Asset a = load(id);
        if (deptSide && !access.allowed(a.getUseDeptId())) throw new BizException(HttpStatus.FORBIDDEN, "asset.noAccess");
        List<MoveVO> mv = moves.selectList(new LambdaQueryWrapper<Move>().eq(Move::getAssetId, id).orderByDesc(Move::getCreatedAt)).stream()
                .map(this::moveVO).toList();
        List<RepairService.RepairVO> rp = repairs.selectList(new LambdaQueryWrapper<Repair>().eq(Repair::getAssetId, id).orderByDesc(Repair::getReportedAt))
                .stream().map(r -> RepairService.toVO(r, a, access)).toList();
        List<ScrapService.ScrapVO> sc = scraps.selectList(new LambdaQueryWrapper<Scrap>().eq(Scrap::getAssetId, id).orderByDesc(Scrap::getAppliedAt))
                .stream().map(s -> ScrapService.toVO(s, a, access)).toList();
        BigDecimal cost = rp.stream().filter(r -> Repair.DONE.equals(r.status()) && r.cost() != null).map(RepairService.RepairVO::cost)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new CardDetail(toVO(a, dep.categoryNames()), mv, rp, sc, deptSide ? List.of() : dep.ofAsset(id), cost);
    }

    CardVO toVO(Asset a, Map<Long, String> cats) {
        boolean locked = a.getDepMonths() > a.getInitDepMonths();
        return new CardVO(a.getId(), a.getAssetNo(), a.getName(), a.getNameEn(), a.getCategoryId(), cats.get(a.getCategoryId()), a.getModel(), a.getBrand(),
                a.getSerialNo(), a.getSupplierName(), a.getPurchaseDate(), a.getStartDate(), a.getInvoiceNo(), a.getWarrantyUntil(), a.getOriginalValue(),
                a.getResidualRate(), a.getLifeMonths(), DepreciationService.monthly(a), a.getAccDep(), a.getOriginalValue().subtract(a.getAccDep()),
                a.getDepMonths(), a.getLastDepPeriod(), a.getInitDepAmount(), a.getInitDepMonths(), a.getInitDepPeriod(), a.getStatus(), a.getUseDeptId(),
                access.deptLabel(a.getUseDeptId()), a.getKeeper(), a.getLocation(), a.getRepairing() == 1, a.getScrapPending() == 1,
                a.getWarrantyUntil() != null && !a.getWarrantyUntil().isBefore(LocalDate.now()), locked, a.getScrapDate(), a.getScrapNetValue(),
                a.getRemark(), a.getCreatedAt(), a.getVersion());
    }

    MoveVO moveVO(Move m) {
        return new MoveVO(m.getId(), m.getMoveType(), m.getFromDeptId(), access.deptLabel(m.getFromDeptId()), m.getToDeptId(), access.deptLabel(m.getToDeptId()),
                m.getFromKeeper(), m.getToKeeper(), m.getMoveDate(), m.getRemark(), m.getOperatorName(), m.getCreatedAt());
    }

    // ================================================================ 建卡 / 修改

    /** 建卡：copies 台相同设备各建一张卡（出厂编号只给第一张）。指定使用科室即为在用。 */
    @Transactional
    public List<CardVO> create(CardForm f) {
        int copies = f.copies() == null ? 1 : f.copies();
        if (copies < 1 || copies > MAX_COPIES) throw new BizException("asset.copiesRange", MAX_COPIES);
        Category c = category(f.categoryId());
        if (c.getStatus() != 1) throw new BizException("asset.categoryDisabled", c.getName());
        if (f.useDeptId() != null) access.requireDept(f.useDeptId());
        List<CardVO> out = new ArrayList<>();
        Map<Long, String> cats = dep.categoryNames();
        for (int i = 0; i < copies; i++) {
            Asset a = new Asset();
            a.setAssetNo(seq.next("EQP_ASSET_NO"));
            fill(a, f, c, true);
            if (i > 0) a.setSerialNo(null);
            a.setAccDep(BigDecimal.ZERO);
            a.setDepMonths(0);
            a.setInitDepAmount(BigDecimal.ZERO);
            a.setInitDepMonths(0);
            a.setRepairing(0);
            a.setScrapPending(0);
            a.setUseDeptId(f.useDeptId());
            a.setStatus(f.useDeptId() == null ? Asset.IDLE : Asset.IN_USE);
            a.setKeeper(AssetAccess.trim(f.keeper(), 50));
            a.setLocation(AssetAccess.trim(f.location(), 100));
            assets.insert(a);
            move(a, Move.CREATE, null, a.getUseDeptId(), null, a.getKeeper(), a.getStartDate(), null);
            out.add(toVO(assets.selectById(a.getId()), cats));
        }
        return out;
    }

    /** 期初导入一张卡（导入类型 EQP_ASSET 调用）。 */
    @Transactional
    public Asset importCard(CardForm f, String assetNo, Integer initMonths, BigDecimal initAmount, String initPeriod) {
        Category c = category(f.categoryId());
        if (f.useDeptId() != null) access.requireDept(f.useDeptId());
        Asset a = new Asset();
        String no = AssetAccess.trim(assetNo, 20);
        if (no != null && assets.selectCount(new LambdaQueryWrapper<Asset>().eq(Asset::getAssetNo, no)) > 0) throw new BizException("asset.noDuplicate", no);
        a.setAssetNo(no != null ? no : seq.next("EQP_ASSET_NO"));
        fill(a, f, c, true);
        int months = initMonths == null ? 0 : initMonths;
        BigDecimal amount = initAmount == null ? BigDecimal.ZERO : initAmount.setScale(2, RoundingMode.HALF_UP);
        if (months < 0 || months > a.getLifeMonths()) throw new BizException("asset.initMonthsRange", a.getLifeMonths());
        if (amount.signum() < 0 || amount.compareTo(DepreciationService.depreciable(a)) > 0)
            throw new BizException("asset.initAmountRange", DepreciationService.depreciable(a).toPlainString());
        if ((months == 0) != (amount.signum() == 0)) throw new BizException("asset.initPair");
        String period = null;
        if (months > 0) {
            period = initPeriod == null || initPeriod.isBlank() ? YearMonth.now().minusMonths(1).toString() : DepreciationService.checkPeriod(initPeriod.trim());
            if (period.compareTo(DepreciationService.ym(a.getStartDate())) <= 0) throw new BizException("asset.initPeriodBeforeStart");
            if (period.compareTo(DepreciationService.currentPeriod()) > 0) throw new BizException("asset.futurePeriod", period);
        }
        a.setInitDepMonths(months);
        a.setInitDepAmount(amount);
        a.setInitDepPeriod(period);
        a.setAccDep(amount);
        a.setDepMonths(months);
        a.setLastDepPeriod(period);
        a.setRepairing(0);
        a.setScrapPending(0);
        a.setUseDeptId(f.useDeptId());
        a.setStatus(f.useDeptId() == null ? Asset.IDLE : Asset.IN_USE);
        a.setKeeper(AssetAccess.trim(f.keeper(), 50));
        a.setLocation(AssetAccess.trim(f.location(), 100));
        assets.insert(a);
        move(a, Move.IMPORT, null, a.getUseDeptId(), null, a.getKeeper(), LocalDate.now(), null);
        return a;
    }

    /** 已开始计提（超过期初月数）后，原值、残值率、使用月数、启用日期不能再改。 */
    @Transactional
    public CardVO update(Long id, CardForm f) {
        Asset a = load(id);
        if (Asset.SCRAPPED.equals(a.getStatus())) throw new BizException("asset.scrapped", a.getAssetNo());
        Category c = category(f.categoryId());
        boolean locked = a.getDepMonths() > a.getInitDepMonths();
        BigDecimal ov = a.getOriginalValue(), rr = a.getResidualRate();
        Integer lm = a.getLifeMonths();
        LocalDate sd = a.getStartDate();
        fill(a, f, c, !locked);
        if (locked && (f.originalValue() != null && f.originalValue().compareTo(ov) != 0 || f.residualRate() != null && f.residualRate().compareTo(rr) != 0
                || f.lifeMonths() != null && !f.lifeMonths().equals(lm) || f.startDate() != null && !f.startDate().equals(sd)))
            throw new BizException("asset.financeLocked");
        if (!locked && a.getInitDepMonths() > 0 && (a.getInitDepMonths() > a.getLifeMonths()
                || a.getInitDepAmount().compareTo(DepreciationService.depreciable(a)) > 0)) throw new BizException("asset.initConflict");
        a.setKeeper(AssetAccess.trim(f.keeper(), 50));
        a.setLocation(AssetAccess.trim(f.location(), 100));
        if (assets.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
        move(a, Move.EDIT, a.getUseDeptId(), a.getUseDeptId(), null, null, LocalDate.now(), null);
        return toVO(assets.selectById(id), dep.categoryNames());
    }

    private void fill(Asset a, CardForm f, Category c, boolean finance) {
        String name = AssetAccess.trim(f.name(), 100);
        if (name == null) throw new BizException("asset.nameRequired");
        a.setName(name);
        a.setNameEn(AssetAccess.trim(f.nameEn(), 200));
        a.setCategoryId(c.getId());
        a.setModel(AssetAccess.trim(f.model(), 100));
        a.setBrand(AssetAccess.trim(f.brand(), 100));
        a.setSerialNo(AssetAccess.trim(f.serialNo(), 64));
        a.setSupplierName(AssetAccess.trim(f.supplierName(), 100));
        a.setPurchaseDate(f.purchaseDate());
        a.setInvoiceNo(AssetAccess.trim(f.invoiceNo(), 50));
        a.setWarrantyUntil(f.warrantyUntil());
        a.setRemark(AssetAccess.trim(f.remark(), 200));
        if (!finance) return;
        if (f.startDate() == null) throw new BizException("asset.startDateRequired");
        if (f.startDate().isAfter(LocalDate.now())) throw new BizException("asset.startDateFuture");
        if (f.purchaseDate() != null && f.purchaseDate().isAfter(f.startDate())) throw new BizException("asset.purchaseAfterStart");
        if (f.originalValue() == null || f.originalValue().signum() <= 0 || f.originalValue().stripTrailingZeros().scale() > 2)
            throw new BizException("asset.originalValueInvalid");
        BigDecimal r = f.residualRate() == null ? c.getResidualRate() : f.residualRate();
        checkRate(r);
        int life = f.lifeMonths() == null ? c.getLifeYears() * 12 : f.lifeMonths();
        if (life < 1 || life > 600) throw new BizException("asset.lifeMonthsRange");
        a.setStartDate(f.startDate());
        a.setOriginalValue(f.originalValue());
        a.setResidualRate(r);
        a.setLifeMonths(life);
    }

    // ================================================================ 领用 / 调拨 / 退回

    private Asset movable(Long id) {
        Asset a = load(id);
        if (Asset.SCRAPPED.equals(a.getStatus())) throw new BizException("asset.scrapped", a.getAssetNo());
        if (a.getScrapPending() == 1) throw new BizException("asset.scrapPendingNoMove", a.getAssetNo());
        return a;
    }

    private LocalDate moveDate(Asset a, LocalDate d) {
        LocalDate x = d == null ? LocalDate.now() : d;
        if (x.isAfter(LocalDate.now())) throw new BizException("asset.moveDateFuture");
        if (x.isBefore(a.getStartDate())) throw new BizException("asset.moveDateBeforeStart");
        return x;
    }

    @Transactional
    public CardVO assign(Long id, MoveForm f) {
        Asset a = movable(id);
        if (!Asset.IDLE.equals(a.getStatus())) throw new BizException("asset.notIdle", a.getAssetNo());
        access.requireDept(f.deptId());
        LocalDate d = moveDate(a, f.moveDate());
        a.setStatus(Asset.IN_USE);
        a.setUseDeptId(f.deptId());
        String oldKeeper = a.getKeeper();
        a.setKeeper(AssetAccess.trim(f.keeper(), 50));
        if (f.location() != null) a.setLocation(AssetAccess.trim(f.location(), 100));
        save(a);
        move(a, Move.ASSIGN, null, f.deptId(), oldKeeper, a.getKeeper(), d, f.remark());
        return toVO(assets.selectById(id), dep.categoryNames());
    }

    @Transactional
    public CardVO transfer(Long id, MoveForm f) {
        Asset a = movable(id);
        if (!Asset.IN_USE.equals(a.getStatus())) throw new BizException("asset.notInUse", a.getAssetNo());
        access.requireDept(f.deptId());
        if (f.deptId().equals(a.getUseDeptId())) throw new BizException("asset.sameDept");
        LocalDate d = moveDate(a, f.moveDate());
        Long from = a.getUseDeptId();
        String oldKeeper = a.getKeeper();
        a.setUseDeptId(f.deptId());
        a.setKeeper(AssetAccess.trim(f.keeper(), 50));
        if (f.location() != null) a.setLocation(AssetAccess.trim(f.location(), 100));
        save(a);
        move(a, Move.TRANSFER, from, f.deptId(), oldKeeper, a.getKeeper(), d, f.remark());
        return toVO(assets.selectById(id), dep.categoryNames());
    }

    @Transactional
    public CardVO returnBack(Long id, MoveForm f) {
        Asset a = movable(id);
        if (!Asset.IN_USE.equals(a.getStatus())) throw new BizException("asset.notInUse", a.getAssetNo());
        LocalDate d = moveDate(a, f.moveDate());
        Long from = a.getUseDeptId();
        String oldKeeper = a.getKeeper();
        a.setStatus(Asset.IDLE);
        a.setUseDeptId(null);
        a.setKeeper(null);
        if (f.location() != null) a.setLocation(AssetAccess.trim(f.location(), 100));
        save(a);
        move(a, Move.RETURN, from, null, oldKeeper, null, d, f.remark());
        return toVO(assets.selectById(id), dep.categoryNames());
    }

    void save(Asset a) { if (assets.updateById(a) != 1) throw new BizException("error.concurrentUpdate"); }

    void move(Asset a, String type, Long from, Long to, String fromKeeper, String toKeeper, LocalDate date, String remark) {
        Move m = new Move();
        m.setAssetId(a.getId());
        m.setMoveType(type);
        m.setFromDeptId(from);
        m.setToDeptId(to);
        m.setFromKeeper(fromKeeper);
        m.setToKeeper(toKeeper);
        m.setMoveDate(date);
        m.setRemark(AssetAccess.trim(remark, 200));
        var u = CurrentUser.get();
        m.setOperatorId(u.userId());
        m.setOperatorName(u.displayName());
        moves.insert(m);
    }

    /** 选设备用（报修 / 报废申请）：编号、名称、出厂编号检索，未报废的。deptId 非空时只查该科室。 */
    public List<CardVO> options(String keyword, Long deptId, boolean deptSide) {
        if (deptSide) access.requireMine(deptId);
        QueryWrapper<Asset> w = filter(keyword, null, null, deptId, null, null);
        w.orderByAsc("asset_no").last("LIMIT 30");
        Map<Long, String> cats = dep.categoryNames();
        return assets.selectList(w).stream().map(a -> toVO(a, cats)).toList();
    }
}

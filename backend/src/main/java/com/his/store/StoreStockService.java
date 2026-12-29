package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.his.catalog.Price;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.store.StoreEntities.Stock;
import com.his.store.StoreEntities.StockLog;
import com.his.store.StoreItems.Item;
import com.his.system.service.ParamService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/** 库房批次库存：所有增减都走 {@link #change}，每次变动记一行流水。 */
@Service
public class StoreStockService {
    private final StoreMappers.StockMapper stocks;
    private final StoreMappers.StockLogMapper logs;
    private final StoreMappers.SupplierMapper suppliers;
    private final StoreAccess access;
    private final StoreItems items;
    private final ParamService params;

    public StoreStockService(StoreMappers.StockMapper stocks, StoreMappers.StockLogMapper logs, StoreMappers.SupplierMapper suppliers,
                             StoreAccess access, StoreItems items, ParamService params) {
        this.stocks = stocks; this.logs = logs; this.suppliers = suppliers; this.access = access; this.items = items; this.params = params;
    }

    /** expiryState：EXPIRED 已过期 / NEAR 近效期 / OK / NONE（无效期）。 */
    public record LotVO(Long id, String itemCode, String itemName, String itemNameEn, String spec, String manufacturer, String unit,
                        String packUnit, BigDecimal packQty, String batchNo, LocalDate produceDate, LocalDate expiryDate, String expiryState,
                        BigDecimal qty, BigDecimal costPrice, BigDecimal costAmount, BigDecimal retailPrice, BigDecimal retailAmount,
                        String supplierName, String location) {}

    public record SummaryVO(String itemCode, String itemName, String itemNameEn, String spec, String manufacturer, String unit,
                            String packUnit, BigDecimal packQty, BigDecimal qty, int lots, LocalDate nearestExpiry, String expiryState,
                            BigDecimal costAmount, BigDecimal retailPrice, BigDecimal retailAmount) {}

    public record LogVO(Long id, String itemCode, String itemName, String unit, String batchNo, String changeType, BigDecimal qtyChange,
                        BigDecimal qtyAfter, BigDecimal costPrice, String refType, Long refId, String refNo, String remark,
                        String operatorName, java.time.LocalDateTime createdAt) {}

    public record LotKey(Long storeId, String kind, String itemCode, String batchNo, LocalDate expiryDate, LocalDate produceDate,
                         BigDecimal costPrice, Long supplierId) {}

    // ---------------------------------------------------------------- 增减

    /** 入库到批次（没有则建）：同一批号的效期必须一致。返回批次与变动后数量。 */
    public Stock receive(LotKey k, BigDecimal qty, String type, String refType, Long refId, String refNo, String remark) {
        if (qty == null || qty.signum() <= 0) throw new BizException("store.qtyPositive");
        Stock other = stocks.selectOne(new LambdaQueryWrapper<Stock>().eq(Stock::getStoreId, k.storeId()).eq(Stock::getItemKind, k.kind())
                .eq(Stock::getItemCode, k.itemCode()).eq(Stock::getBatchNo, k.batchNo()).last("LIMIT 1"));
        if (other != null && !Objects.equals(other.getExpiryDate(), k.expiryDate()))
            throw new BizException("store.batchExpiryMismatch", k.batchNo(), String.valueOf(other.getExpiryDate()));
        Stock s = lot(k);
        if (s == null) {
            s = new Stock();
            s.setStoreId(k.storeId());
            s.setItemKind(k.kind());
            s.setItemCode(k.itemCode());
            s.setBatchNo(k.batchNo());
            s.setExpiryDate(k.expiryDate());
            s.setProduceDate(k.produceDate());
            s.setCostPrice(k.costPrice());
            s.setSupplierId(k.supplierId());
            s.setQty(BigDecimal.ZERO);
            // 两张单并发审核同一新批次时唯一索引冲突（PG 会中止整个事务），提示重试
            try { stocks.insert(s); }
            catch (DuplicateKeyException e) { throw new BizException("error.concurrentUpdate"); }
        }
        change(s, qty, type, refType, refId, refNo, remark);
        return stocks.selectById(s.getId());
    }

    /** 同一批号已有库存时效期必须一致（提交前预检，审核入库时 {@link #receive} 再查一次）。 */
    public void checkBatchExpiry(Long storeId, String kind, String itemCode, String itemName, String batchNo, LocalDate expiry) {
        Stock other = stocks.selectOne(new LambdaQueryWrapper<Stock>().eq(Stock::getStoreId, storeId).eq(Stock::getItemKind, kind)
                .eq(Stock::getItemCode, itemCode).eq(Stock::getBatchNo, batchNo).last("LIMIT 1"));
        if (other != null && !Objects.equals(other.getExpiryDate(), expiry))
            throw new BizException("store.batchExpiryMismatchOf", itemName, batchNo, String.valueOf(other.getExpiryDate()));
    }

    private Stock lot(LotKey k) {
        return stocks.selectOne(new LambdaQueryWrapper<Stock>().eq(Stock::getStoreId, k.storeId()).eq(Stock::getItemKind, k.kind())
                .eq(Stock::getItemCode, k.itemCode()).eq(Stock::getBatchNo, k.batchNo()).eq(Stock::getCostPrice, k.costPrice()));
    }

    /** 批次数量增减并记流水；减少后不足时报错。 */
    public BigDecimal change(Stock s, BigDecimal delta, String type, String refType, Long refId, String refNo, String remark) {
        if (stocks.change(s.getId(), delta) != 1) {
            Item i = items.map(s.getItemKind(), List.of(s.getItemCode())).get(s.getItemCode());
            throw new BizException("store.stockNotEnough", i == null ? s.getItemCode() : i.name(), s.getBatchNo(), fmt(s.getQty()), i == null ? "" : i.unit());
        }
        BigDecimal after = stocks.selectById(s.getId()).getQty();
        StockLog l = new StockLog();
        l.setStoreId(s.getStoreId());
        l.setStockId(s.getId());
        l.setItemKind(s.getItemKind());
        l.setItemCode(s.getItemCode());
        l.setBatchNo(s.getBatchNo());
        l.setChangeType(type);
        l.setQtyChange(delta);
        l.setQtyAfter(after);
        l.setCostPrice(s.getCostPrice());
        l.setRefType(refType);
        l.setRefId(refId);
        l.setRefNo(refNo);
        l.setRemark(remark);
        SessionUser u = CurrentUser.getOrNull();
        l.setOperatorName(u == null ? null : u.displayName());
        logs.insert(l);
        return after;
    }

    // ---------------------------------------------------------------- 查询

    String expiryState(LocalDate expiry) {
        if (expiry == null) return "NONE";
        LocalDate today = LocalDate.now();
        if (!expiry.isAfter(today)) return "EXPIRED";
        return expiry.isBefore(today.plusDays(params.getInt("sto.nearExpiryDays", 180))) ? "NEAR" : "OK";
    }

    /** 批次明细；expiry：NEAR 只看近效期与已过期；empty=true 时含数量为 0 的批次。 */
    public PageResult<LotVO> lots(PageQuery q, Long storeId, String kind, String keyword, String itemCode, String expiry, boolean empty) {
        access.require(storeId, kind);
        var w = new LambdaQueryWrapper<Stock>().eq(Stock::getStoreId, storeId).eq(Stock::getItemKind, kind)
                .eq(itemCode != null && !itemCode.isBlank(), Stock::getItemCode, itemCode)
                .gt(!empty, Stock::getQty, BigDecimal.ZERO)
                .orderByAsc(Stock::getItemCode).orderByAsc(Stock::getExpiryDate).orderByAsc(Stock::getId);
        if ("NEAR".equals(expiry)) w.isNotNull(Stock::getExpiryDate).lt(Stock::getExpiryDate, LocalDate.now().plusDays(params.getInt("sto.nearExpiryDays", 180)));
        List<Stock> rows = stocks.selectList(w);
        Map<String, Item> im = items.map(kind, rows.stream().map(Stock::getItemCode).distinct().toList());
        String k = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (!k.isEmpty()) rows = rows.stream().filter(s -> matches(im.get(s.getItemCode()), s.getItemCode(), k)
                || s.getBatchNo().toLowerCase(Locale.ROOT).contains(k)).toList();
        List<Stock> pageRows = slice(rows, q);
        Map<String, Price> pm = items.retailPrices(kind, pageRows.stream().map(Stock::getItemCode).distinct().toList());
        Map<Long, String> sm = supplierNames(pageRows.stream().map(Stock::getSupplierId).filter(Objects::nonNull).distinct().toList());
        Page<Stock> p = q.toPage();
        return new PageResult<>(rows.size(), (int) p.getCurrent(), (int) p.getSize(), pageRows.stream().map(s -> toLotVO(s, im, pm, sm)).toList());
    }

    private LotVO toLotVO(Stock s, Map<String, Item> im, Map<String, Price> pm, Map<Long, String> sm) {
        Item i = im.get(s.getItemCode());
        BigDecimal rp = unitPrice(pm.get(s.getItemCode()));
        return new LotVO(s.getId(), s.getItemCode(), i == null ? s.getItemCode() : i.name(), i == null ? null : i.nameEn(), i == null ? null : i.spec(),
                i == null ? null : i.manufacturer(), i == null ? null : i.unit(), i == null ? null : i.packUnit(), i == null ? null : i.packQty(),
                s.getBatchNo(), s.getProduceDate(), s.getExpiryDate(), expiryState(s.getExpiryDate()), s.getQty(), s.getCostPrice(),
                money(s.getQty().multiply(s.getCostPrice())), rp, rp == null ? null : money(s.getQty().multiply(rp)),
                sm.get(s.getSupplierId()), s.getLocation());
    }

    /** 近效期与已过期仍有库存的批次（效期早于今天 + sto.nearExpiryDays），按效期排序，预警用。 */
    public List<LotVO> expiring(Long storeId, String kind) {
        access.require(storeId, kind);
        List<Stock> rows = stocks.selectList(new LambdaQueryWrapper<Stock>().eq(Stock::getStoreId, storeId).eq(Stock::getItemKind, kind)
                .gt(Stock::getQty, BigDecimal.ZERO).isNotNull(Stock::getExpiryDate)
                .lt(Stock::getExpiryDate, LocalDate.now().plusDays(params.getInt("sto.nearExpiryDays", 180)))
                .orderByAsc(Stock::getExpiryDate).orderByAsc(Stock::getItemCode).last("LIMIT 1000"));
        Map<String, Item> im = items.map(kind, rows.stream().map(Stock::getItemCode).distinct().toList());
        Map<String, Price> pm = items.retailPrices(kind, im.keySet());
        Map<Long, String> sm = supplierNames(rows.stream().map(Stock::getSupplierId).filter(Objects::nonNull).distinct().toList());
        return rows.stream().map(s -> toLotVO(s, im, pm, sm)).toList();
    }

    /** 单个批次（含库房范围校验）。 */
    public LotVO lot(Long stockId) {
        Stock s = stockId == null ? null : stocks.selectById(stockId);
        if (s == null) throw BizException.notFound("stockLot");
        access.require(s.getStoreId(), s.getItemKind());
        return toLotVO(s, items.map(s.getItemKind(), List.of(s.getItemCode())), items.retailPrices(s.getItemKind(), List.of(s.getItemCode())),
                supplierNames(s.getSupplierId() == null ? List.of() : List.of(s.getSupplierId())));
    }

    /** 某批次的全部流水（新的在前）。 */
    public List<LogVO> lotLogs(Long stockId) {
        Stock s = stocks.selectById(stockId);
        Map<String, Item> im = items.map(s.getItemKind(), List.of(s.getItemCode()));
        Item i = im.get(s.getItemCode());
        return logs.selectList(new LambdaQueryWrapper<StockLog>().eq(StockLog::getStockId, stockId).orderByDesc(StockLog::getId)).stream()
                .map(l -> new LogVO(l.getId(), l.getItemCode(), i == null ? l.getItemCode() : i.name(), i == null ? null : i.unit(), l.getBatchNo(),
                        l.getChangeType(), l.getQtyChange(), l.getQtyAfter(), l.getCostPrice(), l.getRefType(), l.getRefId(), l.getRefNo(),
                        l.getRemark(), l.getOperatorName(), l.getCreatedAt())).toList();
    }

    /** 制单选批次：数量 > 0；supplierId 不为空时只列该供应商的批次；usable=true 时不含已过期批次。按品种、效期先到先出排序。 */
    public List<LotVO> lotOptions(Long storeId, String kind, String keyword, Long supplierId, boolean usable) {
        access.require(storeId, kind);
        var w = new LambdaQueryWrapper<Stock>().eq(Stock::getStoreId, storeId).eq(Stock::getItemKind, kind).gt(Stock::getQty, BigDecimal.ZERO)
                .eq(supplierId != null, Stock::getSupplierId, supplierId)
                .orderByAsc(Stock::getItemCode).orderByAsc(Stock::getExpiryDate).orderByAsc(Stock::getId);
        if (usable) w.and(x -> x.isNull(Stock::getExpiryDate).or().gt(Stock::getExpiryDate, LocalDate.now()));
        List<Stock> rows = stocks.selectList(w);
        Map<String, Item> im = items.map(kind, rows.stream().map(Stock::getItemCode).distinct().toList());
        String k = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (!k.isEmpty()) rows = rows.stream().filter(s -> matches(im.get(s.getItemCode()), s.getItemCode(), k) || s.getBatchNo().toLowerCase(Locale.ROOT).contains(k)).toList();
        rows = rows.stream().limit(100).toList();
        Map<Long, String> sm = supplierNames(rows.stream().map(Stock::getSupplierId).filter(Objects::nonNull).distinct().toList());
        return rows.stream().map(s -> {
            Item i = im.get(s.getItemCode());
            return new LotVO(s.getId(), s.getItemCode(), i == null ? s.getItemCode() : i.name(), i == null ? null : i.nameEn(), i == null ? null : i.spec(),
                    i == null ? null : i.manufacturer(), i == null ? null : i.unit(), i == null ? null : i.packUnit(), i == null ? null : i.packQty(),
                    s.getBatchNo(), s.getProduceDate(), s.getExpiryDate(), expiryState(s.getExpiryDate()), s.getQty(), s.getCostPrice(),
                    money(s.getQty().multiply(s.getCostPrice())), null, null, sm.get(s.getSupplierId()), s.getLocation());
        }).toList();
    }

    /** 可用批次（未过期、数量 > 0），按效期先到先出（无效期的排最前）。 */
    public List<Stock> fefo(Long storeId, String kind, String itemCode) {
        List<Stock> rows = stocks.selectList(new LambdaQueryWrapper<Stock>().eq(Stock::getStoreId, storeId).eq(Stock::getItemKind, kind)
                .eq(Stock::getItemCode, itemCode).gt(Stock::getQty, BigDecimal.ZERO)
                .and(x -> x.isNull(Stock::getExpiryDate).or().gt(Stock::getExpiryDate, LocalDate.now())));
        rows.sort(Comparator.comparing((Stock s) -> s.getExpiryDate() == null ? LocalDate.MIN : s.getExpiryDate()).thenComparing(Stock::getId));
        return rows;
    }

    /** 按品种汇总（只含有库存的品种）。 */
    public PageResult<SummaryVO> summary(PageQuery q, Long storeId, String kind, String keyword) {
        access.require(storeId, kind);
        List<Map<String, Object>> rows = new ArrayList<>(stocks.summary(storeId, kind));
        Map<String, Item> im = items.map(kind, rows.stream().map(r -> (String) r.get("code")).toList());
        String k = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        rows.sort(Comparator.comparing(r -> (String) r.get("code")));
        if (!k.isEmpty()) rows = rows.stream().filter(r -> matches(im.get((String) r.get("code")), (String) r.get("code"), k)).toList();
        List<Map<String, Object>> pageRows = slice(rows, q);
        Map<String, Price> pm = items.retailPrices(kind, pageRows.stream().map(r -> (String) r.get("code")).toList());
        Page<Stock> p = q.toPage();
        return new PageResult<>(rows.size(), (int) p.getCurrent(), (int) p.getSize(), pageRows.stream().map(r -> {
            String code = (String) r.get("code");
            Item i = im.get(code);
            BigDecimal qty = (BigDecimal) r.get("qty");
            BigDecimal rp = unitPrice(pm.get(code));
            LocalDate exp = toDate(r.get("expiry"));
            return new SummaryVO(code, i == null ? code : i.name(), i == null ? null : i.nameEn(), i == null ? null : i.spec(),
                    i == null ? null : i.manufacturer(), i == null ? null : i.unit(), i == null ? null : i.packUnit(), i == null ? null : i.packQty(),
                    qty, ((Number) r.get("lots")).intValue(), exp, expiryState(exp), money((BigDecimal) r.get("cost")), rp,
                    rp == null ? null : money(qty.multiply(rp)));
        }).toList());
    }

    public PageResult<LogVO> logs(PageQuery q, Long storeId, String kind, String itemCode, String changeType, LocalDate from, LocalDate to) {
        access.require(storeId, kind);
        var page = logs.selectPage(q.toPage(), new LambdaQueryWrapper<StockLog>().eq(StockLog::getStoreId, storeId).eq(StockLog::getItemKind, kind)
                .eq(itemCode != null && !itemCode.isBlank(), StockLog::getItemCode, itemCode)
                .eq(changeType != null && !changeType.isBlank(), StockLog::getChangeType, changeType)
                .ge(from != null, StockLog::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, StockLog::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(StockLog::getCreatedAt).orderByDesc(StockLog::getId));
        Map<String, Item> im = items.map(kind, page.getRecords().stream().map(StockLog::getItemCode).distinct().toList());
        return PageResult.of(page, l -> {
            Item i = im.get(l.getItemCode());
            return new LogVO(l.getId(), l.getItemCode(), i == null ? l.getItemCode() : i.name(), i == null ? null : i.unit(), l.getBatchNo(),
                    l.getChangeType(), l.getQtyChange(), l.getQtyAfter(), l.getCostPrice(), l.getRefType(), l.getRefId(), l.getRefNo(),
                    l.getRemark(), l.getOperatorName(), l.getCreatedAt());
        });
    }

    // ---------------------------------------------------------------- 工具

    private Map<Long, String> supplierNames(Collection<Long> ids) {
        Map<Long, String> m = new HashMap<>();
        if (!ids.isEmpty()) suppliers.selectByIds(ids).forEach(s -> m.put(s.getId(), s.getName()));
        return m;
    }

    private static boolean matches(Item i, String code, String k) {
        return code.toLowerCase(Locale.ROOT).startsWith(k) || (i != null && (has(i.name(), k) || has(i.nameEn(), k) || has(i.pinyin(), k)));
    }
    private static boolean has(String s, String k) { return s != null && s.toLowerCase(Locale.ROOT).contains(k); }

    private static <T> List<T> slice(List<T> all, PageQuery q) {
        Page<?> p = q.toPage();
        int from = (int) Math.min((p.getCurrent() - 1) * p.getSize(), all.size());
        int to = (int) Math.min(from + p.getSize(), all.size());
        return all.subList(from, to);
    }

    static BigDecimal unitPrice(Price p) { return p == null ? null : p.getUnitPrice(); }
    static BigDecimal money(BigDecimal v) { return v == null ? null : v.setScale(2, RoundingMode.HALF_UP); }
    static String fmt(BigDecimal v) { return v == null ? "0" : v.stripTrailingZeros().toPlainString(); }

    private static LocalDate toDate(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDate d) return d;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        if (o instanceof java.time.LocalDateTime t) return t.toLocalDate();
        if (o instanceof java.sql.Timestamp t) return t.toLocalDateTime().toLocalDate();
        return LocalDate.parse(o.toString().substring(0, 10));
    }
}

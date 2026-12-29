package com.his.pharmacy;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.his.catalog.CatalogServices;
import com.his.catalog.Drug;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.pharmacy.PharmacyEntities.*;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 药房库存：入库、盘点、导入、货位与预警线、流水；发药 / 退药时增减。数量一律为最小单位。 */
@Service
public class StockService {
    private final PharmacyMappers.StockMapper stocks;
    private final PharmacyMappers.StockLogMapper logs;
    private final PharmacyMappers.StockLotMapper lots;
    private final com.his.system.service.ParamService params;
    private final PharmacyMappers.StockDocMapper docs;
    private final PharmacyMappers.StockDocItemMapper docItems;
    private final PharmacyMappers.RxTaskItemMapper taskItems;
    private final CatalogServices.DrugService drugs;
    private final PharmacyAccess access;
    private final SeqService seq;

    public StockService(PharmacyMappers.StockMapper stocks, PharmacyMappers.StockLogMapper logs, PharmacyMappers.StockLotMapper lots,
                        com.his.system.service.ParamService params, PharmacyMappers.StockDocMapper docs,
                        PharmacyMappers.StockDocItemMapper docItems, PharmacyMappers.RxTaskItemMapper taskItems,
                        CatalogServices.DrugService drugs, PharmacyAccess access, SeqService seq) {
        this.stocks = stocks; this.logs = logs; this.lots = lots; this.params = params; this.docs = docs; this.docItems = docItems; this.taskItems = taskItems;
        this.drugs = drugs; this.access = access; this.seq = seq;
    }

    public record StockVO(Long id, Long pharmacyId, String drugCode, String drugName, String drugNameEn, String spec, String drugCategory,
                          String unit, String packUnit, BigDecimal packQty, BigDecimal qty, BigDecimal reserved, BigDecimal available,
                          String location, BigDecimal lowLimit, boolean low, BigDecimal expired) {}
    public record InLine(String drugCode, BigDecimal qty, String unitType, String remark) {}
    public record InForm(Long pharmacyId, String supplier, String remark, List<InLine> lines) {}
    public record CheckLine(String drugCode, BigDecimal bookQty, BigDecimal actualQty, String remark) {}
    public record CheckForm(Long pharmacyId, String remark, List<CheckLine> lines) {}
    public record SettingForm(String location, BigDecimal lowLimit) {}
    public record LogVO(Long id, String drugCode, String drugName, String unit, String changeType, BigDecimal qtyChange, BigDecimal qtyAfter,
                        String refType, Long refId, String refNo, String remark, String operatorName, LocalDateTime createdAt, String batchNo) {}
    public record DocVO(Long id, String docNo, String docType, Long pharmacyId, String pharmacyName, Integer itemCount, String supplier,
                        String remark, String operatorName, LocalDateTime createdAt) {}
    public record DocDetail(DocVO doc, List<StockDocItem> items) {}

    // ---------------------------------------------------------------- 查询

    public PageResult<StockVO> page(PageQuery q, Long pharmacyId, String keyword, boolean lowOnly) {
        access.require(pharmacyId);
        List<StockVO> all = list(pharmacyId, keyword, lowOnly);
        Page<StockVO> p = q.toPage();
        int from = (int) Math.min((p.getCurrent() - 1) * p.getSize(), all.size());
        int to = (int) Math.min(from + p.getSize(), all.size());
        return new PageResult<>(all.size(), (int) p.getCurrent(), (int) p.getSize(), all.subList(from, to));
    }

    /** 低于下限的药品（可用数 &lt; 下限，可用数 = 库存 − 预占 − 过期）。 */
    public List<StockVO> lowStocks(Long pharmacyId) {
        access.require(pharmacyId);
        return list(pharmacyId, null, true);
    }

    private List<StockVO> list(Long pharmacyId, String keyword, boolean lowOnly) {
        List<Stock> rows = stocks.selectList(new LambdaQueryWrapper<Stock>().eq(Stock::getPharmacyId, pharmacyId).orderByAsc(Stock::getDrugCode));
        Map<String, Drug> dm = drugs.mapByCodes(rows.stream().map(Stock::getDrugCode).toList());
        Map<String, BigDecimal> res = reserved(pharmacyId, null);
        Map<String, BigDecimal> exp = expired(pharmacyId, null);
        String k = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<StockVO> all = rows.stream().map(s -> toVO(s, dm.get(s.getDrugCode()), res.getOrDefault(s.getDrugCode(), BigDecimal.ZERO),
                        exp.getOrDefault(s.getDrugCode(), BigDecimal.ZERO)))
                .filter(v -> !lowOnly || v.low())
                .filter(v -> k.isEmpty() || v.drugCode().toLowerCase(Locale.ROOT).startsWith(k) || contains(v.drugName(), k)
                        || contains(v.drugNameEn(), k) || contains(pinyin(dm.get(v.drugCode())), k) || contains(v.location(), k))
                .toList();
        return all;
    }

    private static boolean contains(String s, String k) { return s != null && s.toLowerCase(Locale.ROOT).contains(k); }
    private static String pinyin(Drug d) { return d == null ? null : d.getPinyin(); }

    private static StockVO toVO(Stock s, Drug d, BigDecimal reserved, BigDecimal expired) {
        BigDecimal avail = s.getQty().subtract(reserved).subtract(expired);
        boolean low = s.getLowLimit() != null && avail.compareTo(s.getLowLimit()) < 0;
        return new StockVO(s.getId(), s.getPharmacyId(), s.getDrugCode(), d == null ? s.getDrugCode() : d.getName(), d == null ? null : d.getNameEn(),
                d == null ? null : d.getSpec(), d == null ? null : d.getDrugCategory(), d == null ? null : d.getUnit(),
                d == null ? null : d.getPackUnit(), d == null ? null : d.getPackQty(), s.getQty(), reserved, avail, s.getLocation(), s.getLowLimit(), low, expired);
    }

    /** 已预占数量；codes 为 null 时取全部药品。 */
    public Map<String, BigDecimal> reserved(Long pharmacyId, Collection<String> codes) {
        if (codes != null && codes.isEmpty()) return Map.of();
        Map<String, BigDecimal> m = new HashMap<>();
        for (Map<String, Object> r : taskItems.reserved(pharmacyId, codes)) m.put((String) r.get("code"), (BigDecimal) r.get("qty"));
        return m;
    }

    /** 可用 = 库存 - 已预占；没有库存记录的为 0。 */
    public Map<String, BigDecimal> available(Long pharmacyId, Collection<String> codes) {
        if (codes.isEmpty()) return Map.of();
        Map<String, BigDecimal> res = reserved(pharmacyId, codes);
        Map<String, BigDecimal> m = new HashMap<>();
        codes.forEach(c -> m.put(c, BigDecimal.ZERO.subtract(res.getOrDefault(c, BigDecimal.ZERO))));
        Map<String, BigDecimal> exp = expired(pharmacyId, codes);
        stocks.selectList(new LambdaQueryWrapper<Stock>().eq(Stock::getPharmacyId, pharmacyId).in(Stock::getDrugCode, codes))
                .forEach(s -> m.put(s.getDrugCode(), s.getQty().subtract(res.getOrDefault(s.getDrugCode(), BigDecimal.ZERO))
                        .subtract(exp.getOrDefault(s.getDrugCode(), BigDecimal.ZERO))));
        return m;
    }

    /** 一个药房一种药的可用量（应急服务器同步用）。 */
    public record AvailRow(Long pharmacyId, String drugCode, BigDecimal qty) {}

    /** 全部药房、全部药品的可用量（库存 - 预占 - 过期）。 */
    public List<AvailRow> availableAll() {
        Map<Long, Map<String, BigDecimal>> res = new HashMap<>(), exp = new HashMap<>();
        List<AvailRow> out = new ArrayList<>();
        for (Stock s : stocks.selectList(new LambdaQueryWrapper<Stock>().orderByAsc(Stock::getPharmacyId).orderByAsc(Stock::getDrugCode))) {
            Map<String, BigDecimal> r = res.computeIfAbsent(s.getPharmacyId(), id -> reserved(id, null));
            Map<String, BigDecimal> e = exp.computeIfAbsent(s.getPharmacyId(), id -> expired(id, null));
            BigDecimal q = s.getQty().subtract(r.getOrDefault(s.getDrugCode(), BigDecimal.ZERO)).subtract(e.getOrDefault(s.getDrugCode(), BigDecimal.ZERO));
            out.add(new AvailRow(s.getPharmacyId(), s.getDrugCode(), q.max(BigDecimal.ZERO)));
        }
        return out;
    }

    /** 已过期批次数量（不能发药，可用量要扣掉）；codes 为 null 时取全部。 */
    public Map<String, BigDecimal> expired(Long pharmacyId, Collection<String> codes) {
        if (codes != null && codes.isEmpty()) return Map.of();
        Map<String, BigDecimal> m = new HashMap<>();
        for (Map<String, Object> r : lots.expired(pharmacyId, codes)) m.put((String) r.get("code"), (BigDecimal) r.get("qty"));
        return m;
    }

    public PageResult<LogVO> logs(PageQuery q, Long pharmacyId, String drugCode, String changeType, LocalDate from, LocalDate to) {
        access.require(pharmacyId);
        var page = logs.selectPage(q.toPage(), new LambdaQueryWrapper<StockLog>().eq(StockLog::getPharmacyId, pharmacyId)
                .eq(drugCode != null && !drugCode.isBlank(), StockLog::getDrugCode, drugCode)
                .eq(changeType != null && !changeType.isBlank(), StockLog::getChangeType, changeType)
                .ge(from != null, StockLog::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, StockLog::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(StockLog::getCreatedAt).orderByDesc(StockLog::getId));
        Map<String, Drug> dm = drugs.mapByCodes(page.getRecords().stream().map(StockLog::getDrugCode).distinct().toList());
        return PageResult.of(page, l -> {
            Drug d = dm.get(l.getDrugCode());
            return new LogVO(l.getId(), l.getDrugCode(), d == null ? l.getDrugCode() : d.getName(), d == null ? null : d.getUnit(), l.getChangeType(),
                    l.getQtyChange(), l.getQtyAfter(), l.getRefType(), l.getRefId(), l.getRefNo(), l.getRemark(), l.getOperatorName(), l.getCreatedAt(), l.getBatchNo());
        });
    }

    public PageResult<DocVO> docs(PageQuery q, Long pharmacyId, String docType, LocalDate from, LocalDate to) {
        access.require(pharmacyId);
        var page = docs.selectPage(q.toPage(), new LambdaQueryWrapper<StockDoc>().eq(StockDoc::getPharmacyId, pharmacyId)
                .eq(docType != null && !docType.isBlank(), StockDoc::getDocType, docType)
                .ge(from != null, StockDoc::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, StockDoc::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(StockDoc::getCreatedAt));
        String name = access.name(pharmacyId);
        return PageResult.of(page, d -> docVO(d, name));
    }

    public DocDetail doc(Long id) {
        StockDoc d = docs.selectById(id);
        if (d == null) throw BizException.notFound("stockDoc");
        access.require(d.getPharmacyId());
        return new DocDetail(docVO(d, access.name(d.getPharmacyId())), docItems.selectList(new LambdaQueryWrapper<StockDocItem>()
                .eq(StockDocItem::getDocId, id).orderByAsc(StockDocItem::getDrugCode)));
    }

    private static DocVO docVO(StockDoc d, String pharmacyName) {
        return new DocVO(d.getId(), d.getDocNo(), d.getDocType(), d.getPharmacyId(), pharmacyName, d.getItemCount(), d.getSupplier(),
                d.getRemark(), d.getOperatorName(), d.getCreatedAt());
    }

    // ---------------------------------------------------------------- 入库 / 盘点 / 设置

    @Transactional
    public DocDetail stockIn(InForm f) {
        access.require(f.pharmacyId());
        List<InLine> lines = f.lines() == null ? List.of() : f.lines();
        if (lines.isEmpty()) throw new BizException("pharmacy.linesRequired");
        Set<String> seen = new HashSet<>();
        Map<String, Drug> dm = drugs.mapByCodes(lines.stream().map(InLine::drugCode).toList());
        StockDoc doc = newDoc(StockDoc.IN, "STOCK_IN_NO", f.pharmacyId(), lines.size(), trim(f.supplier(), 100), trim(f.remark(), 200));
        for (InLine l : lines) {
            Drug d = requireDrug(dm, l.drugCode());
            if (!seen.add(d.getCode())) throw new BizException("pharmacy.duplicateDrug", d.getName());
            BigDecimal qty = toBase(d, l.qty(), l.unitType());
            BigDecimal after = change(f.pharmacyId(), d.getCode(), qty, StockLog.IN, "DOC", doc.getId(), doc.getDocNo(), trim(l.remark(), 200));
            docItems.insert(docItem(doc.getId(), d, null, null, qty, after, l.remark()));
        }
        return doc(doc.getId());
    }

    /** 盘点：差异 = 实盘 - 账面（账面为开始盘点时的数），库存按差异增减，期间发生的发药不受影响。 */
    @Transactional
    public DocDetail check(CheckForm f) {
        access.require(f.pharmacyId());
        List<CheckLine> lines = f.lines() == null ? List.of() : f.lines();
        if (lines.isEmpty()) throw new BizException("pharmacy.linesRequired");
        Set<String> seen = new HashSet<>();
        Map<String, Drug> dm = drugs.mapByCodes(lines.stream().map(CheckLine::drugCode).toList());
        StockDoc doc = newDoc(StockDoc.CHECK, "STOCK_CHECK_NO", f.pharmacyId(), lines.size(), null, trim(f.remark(), 200));
        for (CheckLine l : lines) {
            Drug d = requireDrug(dm, l.drugCode());
            if (!seen.add(d.getCode())) throw new BizException("pharmacy.duplicateDrug", d.getName());
            if (l.actualQty() == null || l.actualQty().signum() < 0) throw new BizException("pharmacy.actualQtyInvalid", d.getName());
            BigDecimal book = l.bookQty() == null ? BigDecimal.ZERO : l.bookQty();
            BigDecimal diff = l.actualQty().subtract(book);
            BigDecimal after = diff.signum() == 0 ? current(f.pharmacyId(), d.getCode())
                    : change(f.pharmacyId(), d.getCode(), diff, StockLog.CHECK, "DOC", doc.getId(), doc.getDocNo(), trim(l.remark(), 200));
            docItems.insert(docItem(doc.getId(), d, book, l.actualQty(), diff, after, l.remark()));
        }
        return doc(doc.getId());
    }

    @Transactional
    public StockVO setting(Long id, SettingForm f) {
        Stock s = stocks.selectById(id);
        if (s == null) throw BizException.notFound("stock");
        access.require(s.getPharmacyId());
        if (f.lowLimit() != null && f.lowLimit().signum() < 0) throw new BizException("pharmacy.qtyPositive");
        s.setLocation(trim(f.location(), 30));
        s.setLowLimit(f.lowLimit());
        if (stocks.updateById(s) != 1) throw new BizException("error.concurrentUpdate");
        s = stocks.selectById(id);
        return toVO(s, drugs.findByCode(s.getDrugCode()), reserved(s.getPharmacyId(), List.of(s.getDrugCode())).getOrDefault(s.getDrugCode(), BigDecimal.ZERO),
                expired(s.getPharmacyId(), List.of(s.getDrugCode())).getOrDefault(s.getDrugCode(), BigDecimal.ZERO));
    }

    /** Excel 导入一行入库（调用方已在行事务内）。 */
    public void importIn(Long pharmacyId, String drugCode, BigDecimal qty, String unitType, String location, String remark) {
        access.require(pharmacyId);
        Drug d = drugs.requireByCode(drugCode);
        BigDecimal base = toBase(d, qty, unitType);
        change(pharmacyId, d.getCode(), base, StockLog.IMPORT, null, null, null, trim(remark, 200));
        if (location != null && !location.isBlank()) {
            Stock s = row(pharmacyId, d.getCode());
            s.setLocation(trim(location, 30));
            stocks.updateById(s);
        }
    }

    // ---------------------------------------------------------------- 库存增减（发药 / 退药也走这里）

    /** 增减库存并记流水，返回变动后的库存。减少时库存不足抛错。 */
    public BigDecimal change(Long pharmacyId, String drugCode, BigDecimal delta, String type, String refType, Long refId, String refNo, String remark) {
        return changeLots(pharmacyId, drugCode, delta, type, refType, refId, refNo, remark, null, null, null, null);
    }

    /** 发药扣库存（按效期先到先出、跳过过期批次），流水记下发药明细 itemId，供退药退回原批次、批号追溯。 */
    public BigDecimal dispense(Long pharmacyId, String drugCode, BigDecimal qty, String type, String refType, Long refId, String refNo,
                               String remark, Long itemId) {
        return changeLots(pharmacyId, drugCode, qty.negate(), type, refType, refId, refNo, remark, null, null, itemId, null);
    }

    /**
     * 退药回库存：退回发药明细 itemId 实际发出的批次（后发出的批次先退），每个批次最多退回它发出未退的数量；
     * 找不到发药批次（批次管理之前发出的药）时退入期初批次。dispenseType 为对应的发药类型。
     */
    public BigDecimal giveBack(Long pharmacyId, String drugCode, BigDecimal qty, String type, String refType, Long refId, String refNo,
                               String remark, Long itemId, String dispenseType) {
        return changeLots(pharmacyId, drugCode, qty, type, refType, refId, refNo, remark, null, null, itemId, dispenseType);
    }

    /** 入到指定批次时的批次信息（批号 + 进价确定一个批次）。 */
    public record LotSpec(String batchNo, LocalDate expiryDate, LocalDate produceDate, BigDecimal costPrice, Long supplierId) {}

    /**
     * 增减库存（总数 + 批次）并按批次记流水，返回变动后的总数。
     * 增加：spec 不为空入该批次，否则入期初批次；减少：lotId 不为空从该批次扣，否则按效期先到先出（无效期的期初批次最先），
     * 发药时跳过已过期批次。总数行的原子更新同时起到按药品串行的作用，批次在其后更新。
     */
    public BigDecimal changeLots(Long pharmacyId, String drugCode, BigDecimal delta, String type, String refType, Long refId, String refNo,
                                 String remark, LotSpec spec, Long lotId, Long itemId, String undoType) {
        Stock s = row(pharmacyId, drugCode);
        if (s == null) {
            if (delta.signum() < 0) throw new BizException("pharmacy.stockNotEnough", drugName(drugCode), "0", "");
            s = new Stock();
            s.setPharmacyId(pharmacyId);
            s.setDrugCode(drugCode);
            s.setQty(BigDecimal.ZERO);
            stocks.insert(s);
        }
        if (stocks.change(s.getId(), delta) != 1) {
            Drug d = drugs.findByCode(drugCode);
            throw new BizException(StockLog.CHECK.equals(type) ? "pharmacy.negativeStock" : "pharmacy.stockNotEnough",
                    d == null ? drugCode : d.getName(), fmt(s.getQty()), d == null ? "" : d.getUnit());
        }
        BigDecimal after = stocks.selectById(s.getId()).getQty();
        BigDecimal before = after.subtract(delta);
        syncInit(pharmacyId, drugCode, before);
        List<Object[]> pieces = new ArrayList<>();   // {lot, delta}
        if (delta.signum() > 0 && spec == null && itemId != null && undoType != null) {
            BigDecimal left = delta;
            for (Map<String, Object> m : logs.outstanding(itemId, pharmacyId, drugCode, undoType, type)) {
                if (left.signum() <= 0) break;
                BigDecimal out = num(m.get("net")).negate();
                if (out.signum() <= 0) continue;
                StockLot lot = lots.selectById(((Number) m.get("lot")).longValue());
                if (lot == null) continue;
                BigDecimal put = out.min(left);
                if (lots.change(lot.getId(), put) != 1) throw new BizException("error.concurrentUpdate");
                pieces.add(new Object[]{lot, put});
                left = left.subtract(put);
            }
            if (left.signum() > 0) {
                StockLot lot = initLot(pharmacyId, drugCode);
                if (lots.change(lot.getId(), left) != 1) throw new BizException("error.concurrentUpdate");
                pieces.add(new Object[]{lot, left});
            }
        } else if (delta.signum() > 0 && spec == null && lotId != null) {
            StockLot lot = lots.selectById(lotId);
            if (lot == null || !lot.getPharmacyId().equals(pharmacyId) || !lot.getDrugCode().equals(drugCode)) throw BizException.notFound("stockLot");
            if (lots.change(lot.getId(), delta) != 1) throw new BizException("error.concurrentUpdate");
            pieces.add(new Object[]{lot, delta});
        } else if (delta.signum() >= 0) {
            StockLot lot = spec == null ? initLot(pharmacyId, drugCode) : lotFor(pharmacyId, drugCode, spec);
            if (delta.signum() > 0 && lots.change(lot.getId(), delta) != 1) throw new BizException("error.concurrentUpdate");
            pieces.add(new Object[]{lot, delta});
        } else if (lotId != null) {
            StockLot lot = lots.selectById(lotId);
            if (lot == null || !lot.getPharmacyId().equals(pharmacyId) || !lot.getDrugCode().equals(drugCode)) throw BizException.notFound("stockLot");
            if (lots.change(lot.getId(), delta) != 1)
                throw new BizException("pharmacy.lotNotEnough", drugName(drugCode), lot.getBatchNo(), fmt(lot.getQty()));
            pieces.add(new Object[]{lot, delta});
        } else {
            boolean dispense = StockLog.DISPENSE.equals(type) || IpDispenseService.STOCK_DISPENSE.equals(type);
            LocalDate today = LocalDate.now();
            BigDecimal need = delta.negate(), expiredQty = BigDecimal.ZERO;
            List<StockLot> avail = lots.selectList(new LambdaQueryWrapper<StockLot>().eq(StockLot::getPharmacyId, pharmacyId)
                    .eq(StockLot::getDrugCode, drugCode).gt(StockLot::getQty, BigDecimal.ZERO));
            avail.sort(Comparator.comparing((StockLot l) -> l.getExpiryDate() == null ? LocalDate.MIN : l.getExpiryDate()).thenComparing(StockLot::getId));
            for (StockLot lot : avail) {
                if (need.signum() <= 0) break;
                if (dispense && lot.getExpiryDate() != null && !lot.getExpiryDate().isAfter(today)) { expiredQty = expiredQty.add(lot.getQty()); continue; }
                BigDecimal take = lot.getQty().min(need);
                if (lots.change(lot.getId(), take.negate()) != 1) throw new BizException("error.concurrentUpdate");
                pieces.add(new Object[]{lot, take.negate()});
                need = need.subtract(take);
            }
            if (need.signum() > 0) {
                if (expiredQty.signum() > 0) throw new BizException("pharmacy.onlyExpiredLeft", drugName(drugCode), fmt(expiredQty));
                throw new BizException("pharmacy.stockNotEnough", drugName(drugCode), fmt(before), "");
            }
        }
        SessionUser u = CurrentUser.getOrNull();
        BigDecimal running = before;
        for (Object[] p : pieces) {
            StockLot lot = (StockLot) p[0];
            BigDecimal d = (BigDecimal) p[1];
            running = running.add(d);
            StockLog l = new StockLog();
            l.setPharmacyId(pharmacyId);
            l.setDrugCode(drugCode);
            l.setLotId(lot.getId());
            l.setBatchNo(lot.getBatchNo());
            l.setChangeType(type);
            l.setQtyChange(d);
            l.setQtyAfter(running);
            l.setRefType(refType);
            l.setRefId(refId);
            l.setRefNo(refNo);
            l.setRemark(remark);
            l.setItemId(itemId);
            l.setOperatorName(u == null ? null : u.displayName());
            logs.insert(l);
        }
        return after;
    }

    /** 发药明细用到的批次：dispensed 发出数量、returned 已退回数量（均为最小单位，正数）。 */
    public record LotUse(Long lotId, String batchNo, LocalDate expiryDate, BigDecimal dispensed, BigDecimal returned) {}

    /** 一批发药明细各自用到的批次（按发出先后）。 */
    public Map<Long, List<LotUse>> lotUses(Collection<Long> itemIds) {
        List<Long> ids = itemIds == null ? List.of() : itemIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        List<Map<String, Object>> rows = logs.uses(ids);
        Map<Long, StockLot> lm = new HashMap<>();
        List<Long> lotIds = rows.stream().map(m -> ((Number) m.get("lot")).longValue()).distinct().toList();
        if (!lotIds.isEmpty()) lots.selectByIds(lotIds).forEach(l -> lm.put(l.getId(), l));
        Map<Long, List<LotUse>> out = new HashMap<>();
        for (Map<String, Object> m : rows) {
            Long lot = ((Number) m.get("lot")).longValue();
            StockLot l = lm.get(lot);
            out.computeIfAbsent(((Number) m.get("item")).longValue(), k -> new ArrayList<>())
                    .add(new LotUse(lot, (String) m.get("batch"), l == null ? null : l.getExpiryDate(), num(m.get("dispensed")), num(m.get("returned"))));
        }
        return out;
    }

    /** 批次合计少于总数时（如演示脚本直接写入的库存），差额补进期初批次，保证两者一致。 */
    private void syncInit(Long pharmacyId, String drugCode, BigDecimal total) {
        BigDecimal diff = total.subtract(lots.total(pharmacyId, drugCode));
        if (diff.signum() > 0 && lots.change(initLot(pharmacyId, drugCode).getId(), diff) != 1) throw new BizException("error.concurrentUpdate");
    }

    private StockLot initLot(Long pharmacyId, String drugCode) {
        return lotFor(pharmacyId, drugCode, new LotSpec(StockLot.INIT_BATCH, null, null, BigDecimal.ZERO, null));
    }

    private StockLot lotFor(Long pharmacyId, String drugCode, LotSpec spec) {
        BigDecimal cost = spec.costPrice() == null ? BigDecimal.ZERO : spec.costPrice();
        StockLot l = lots.selectOne(new LambdaQueryWrapper<StockLot>().eq(StockLot::getPharmacyId, pharmacyId).eq(StockLot::getDrugCode, drugCode)
                .eq(StockLot::getBatchNo, spec.batchNo()).eq(StockLot::getCostPrice, cost));
        if (l != null) return l;
        l = new StockLot();
        l.setPharmacyId(pharmacyId);
        l.setDrugCode(drugCode);
        l.setBatchNo(spec.batchNo());
        l.setExpiryDate(spec.expiryDate());
        l.setProduceDate(spec.produceDate());
        l.setCostPrice(cost);
        l.setQty(BigDecimal.ZERO);
        l.setSupplierId(spec.supplierId());
        l.setSource(StockLot.INIT_BATCH.equals(spec.batchNo()) ? StockLot.SRC_INIT : StockLot.SRC_STORE);
        try { lots.insert(l); }
        catch (org.springframework.dao.DuplicateKeyException e) { throw new BizException("error.concurrentUpdate"); }
        return l;
    }

    // ---------------------------------------------------------------- 批次（库房调拨用）

    /** expiryState：EXPIRED / NEAR（参数 sto.nearExpiryDays）/ OK / NONE。 */
    public record LotVO(Long id, String drugCode, String drugName, String drugNameEn, String spec, String unit, String packUnit, BigDecimal packQty,
                        String batchNo, LocalDate produceDate, LocalDate expiryDate, String expiryState, BigDecimal costPrice, BigDecimal qty,
                        Long supplierId, String source) {}

    /** 药房批次（数量 > 0），drugCode / keyword 可选。 */
    public List<LotVO> lots(Long pharmacyId, String drugCode, String keyword) {
        access.require(pharmacyId);
        List<StockLot> rows = lots.selectList(new LambdaQueryWrapper<StockLot>().eq(StockLot::getPharmacyId, pharmacyId)
                .eq(drugCode != null && !drugCode.isBlank(), StockLot::getDrugCode, drugCode).gt(StockLot::getQty, BigDecimal.ZERO)
                .orderByAsc(StockLot::getDrugCode).orderByAsc(StockLot::getExpiryDate).orderByAsc(StockLot::getId));
        Map<String, Drug> dm = drugs.mapByCodes(rows.stream().map(StockLot::getDrugCode).distinct().toList());
        String k = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        int near = params.getInt("sto.nearExpiryDays", 180);
        return rows.stream().filter(l -> k.isEmpty() || l.getDrugCode().startsWith(k) || l.getBatchNo().toLowerCase(Locale.ROOT).contains(k)
                        || contains(dm.get(l.getDrugCode()) == null ? null : dm.get(l.getDrugCode()).getName(), k) || contains(pinyin(dm.get(l.getDrugCode())), k))
                .map(l -> lotVO(l, dm.get(l.getDrugCode()), near)).toList();
    }

    /** 盘点调整某批次（delta 可正可负），记盘点流水；调整后批次或总数不足 0 时报错。 */
    public BigDecimal adjustLot(Long lotId, BigDecimal delta, Long refId, String refNo, String remark) {
        StockLot l = lotId == null ? null : lots.selectById(lotId);
        if (l == null) throw BizException.notFound("stockLot");
        if (delta == null || delta.signum() == 0) return l.getQty();
        return changeLots(l.getPharmacyId(), l.getDrugCode(), delta, StockLog.CHECK, "STO_CHECK", refId, refNo, remark, null, lotId, null, null);
    }

    /** 各药品货位（未设置的不在结果里）。 */
    public Map<String, String> locations(Long pharmacyId) {
        Map<String, String> m = new HashMap<>();
        stocks.selectList(new LambdaQueryWrapper<Stock>().eq(Stock::getPharmacyId, pharmacyId).isNotNull(Stock::getLocation))
                .forEach(x -> m.put(x.getDrugCode(), x.getLocation()));
        return m;
    }

    /** 某药品在各药房的结存（数量 &gt; 0），调价损益用。 */
    public Map<Long, BigDecimal> qtyByPharmacy(String drugCode) {
        Map<Long, BigDecimal> m = new HashMap<>();
        stocks.selectList(new LambdaQueryWrapper<Stock>().eq(Stock::getDrugCode, drugCode).gt(Stock::getQty, BigDecimal.ZERO))
                .forEach(x -> m.merge(x.getPharmacyId(), x.getQty(), BigDecimal::add));
        return m;
    }

    /** 批次所属药房（不存在返回 null）。 */
    public Long lotPharmacy(Long lotId) {
        StockLot l = lotId == null ? null : lots.selectById(lotId);
        return l == null ? null : l.getPharmacyId();
    }

    public LotVO lot(Long lotId) {
        StockLot l = lots.selectById(lotId);
        if (l == null) throw BizException.notFound("stockLot");
        access.require(l.getPharmacyId());
        return lotVO(l, drugs.findByCode(l.getDrugCode()), params.getInt("sto.nearExpiryDays", 180));
    }

    private static LotVO lotVO(StockLot l, Drug d, int nearDays) {
        LocalDate today = LocalDate.now();
        String state = l.getExpiryDate() == null ? "NONE" : !l.getExpiryDate().isAfter(today) ? "EXPIRED"
                : l.getExpiryDate().isBefore(today.plusDays(nearDays)) ? "NEAR" : "OK";
        return new LotVO(l.getId(), l.getDrugCode(), d == null ? l.getDrugCode() : d.getName(), d == null ? null : d.getNameEn(), d == null ? null : d.getSpec(),
                d == null ? null : d.getUnit(), d == null ? null : d.getPackUnit(), d == null ? null : d.getPackQty(), l.getBatchNo(), l.getProduceDate(),
                l.getExpiryDate(), state, l.getCostPrice(), l.getQty(), l.getSupplierId(), l.getSource());
    }

    /** 库房出库后药房收货：入到同批号同进价的批次。 */
    public void receiveFromStore(Long pharmacyId, String drugCode, BigDecimal qty, LotSpec spec, Long refId, String refNo, String remark) {
        access.require(pharmacyId);
        changeLots(pharmacyId, drugCode, qty, StockLog.STORE_IN, "STO_DOC", refId, refNo, remark, spec, null, null, null);
    }

    /** 药房退库：从指定批次扣（不能动已被处方预占的数量），返回批次信息。 */
    public LotVO returnToStore(Long lotId, BigDecimal qty, Long refId, String refNo, String remark) {
        StockLot l = lots.selectById(lotId);
        if (l == null) throw BizException.notFound("stockLot");
        access.require(l.getPharmacyId());
        BigDecimal avail = available(l.getPharmacyId(), List.of(l.getDrugCode())).getOrDefault(l.getDrugCode(), BigDecimal.ZERO);
        if (qty.compareTo(avail) > 0) throw new BizException("pharmacy.returnExceedsAvailable", drugName(l.getDrugCode()), fmt(avail));
        changeLots(l.getPharmacyId(), l.getDrugCode(), qty.negate(), StockLog.STORE_RET, "STO_DOC", refId, refNo, remark, null, lotId, null, null);
        return lot(lotId);
    }

    /** 退库被药库拒收：退回药房原批次。 */
    public void returnRefused(Long pharmacyId, String drugCode, BigDecimal qty, LotSpec spec, Long refId, String refNo, String remark) {
        changeLots(pharmacyId, drugCode, qty, StockLog.RET_BACK, "STO_DOC", refId, refNo, remark, spec, null, null, null);
    }

    private Stock row(Long pharmacyId, String drugCode) {
        return stocks.selectOne(new LambdaQueryWrapper<Stock>().eq(Stock::getPharmacyId, pharmacyId).eq(Stock::getDrugCode, drugCode));
    }

    private BigDecimal current(Long pharmacyId, String drugCode) {
        Stock s = row(pharmacyId, drugCode);
        return s == null ? BigDecimal.ZERO : s.getQty();
    }

    private String drugName(String code) {
        Drug d = drugs.findByCode(code);
        return d == null ? code : d.getName();
    }

    static String fmt(BigDecimal v) { return v == null ? "0" : v.stripTrailingZeros().toPlainString(); }

    private static Drug requireDrug(Map<String, Drug> dm, String code) {
        Drug d = code == null ? null : dm.get(code.trim());
        if (d == null) throw BizException.notFound("drug");
        return d;
    }

    /** 包装单位换算为最小单位。 */
    private static BigDecimal toBase(Drug d, BigDecimal qty, String unitType) {
        if (qty == null || qty.signum() <= 0) throw new BizException("pharmacy.qtyPositive");
        return "PACK".equals(unitType) && d.getPackQty() != null ? qty.multiply(d.getPackQty()) : qty;
    }

    private StockDoc newDoc(String type, String seqName, Long pharmacyId, int count, String supplier, String remark) {
        StockDoc doc = new StockDoc();
        doc.setId(IdWorker.getId());
        doc.setDocNo(seq.next(seqName));
        doc.setDocType(type);
        doc.setPharmacyId(pharmacyId);
        doc.setItemCount(count);
        doc.setSupplier(supplier);
        doc.setRemark(remark);
        doc.setOperatorName(CurrentUser.get().displayName());
        docs.insert(doc);
        return doc;
    }

    private static StockDocItem docItem(Long docId, Drug d, BigDecimal book, BigDecimal actual, BigDecimal qty, BigDecimal after, String remark) {
        StockDocItem i = new StockDocItem();
        i.setDocId(docId);
        i.setDrugCode(d.getCode());
        i.setDrugName(d.getName());
        i.setSpec(d.getSpec());
        i.setUnit(d.getUnit());
        i.setBookQty(book);
        i.setActualQty(actual);
        i.setQty(qty);
        i.setQtyAfter(after);
        i.setRemark(trim(remark, 200));
        return i;
    }

    static String trim(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    static BigDecimal num(Object o) {
        return o == null ? BigDecimal.ZERO : o instanceof BigDecimal b ? b : new BigDecimal(o.toString());
    }
}

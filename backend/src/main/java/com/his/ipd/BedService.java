package com.his.ipd;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.ChargeItem;
import com.his.catalog.CatalogServices.ChargeItemService;
import com.his.catalog.Price;
import com.his.catalog.PriceService;
import com.his.common.exception.BizException;
import com.his.ipd.IpdEntities.Bed;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/** 床位维护（IPD-02）：病区床位的增改、停用；床位费按床位上设定的收费项目计。 */
@Service
public class BedService {
    public static final String WARD = "WARD";
    static final String BED_FEE = "BED";
    private static final Set<String> BED_FEE_CATEGORY = Set.of("BED");

    private final IpdMappers.BedMapper beds;
    private final DeptService depts;
    private final PriceService prices;
    private final ChargeItemService chargeItems;

    public BedService(IpdMappers.BedMapper beds, DeptService depts, PriceService prices, ChargeItemService chargeItems) {
        this.chargeItems = chargeItems;
        this.beds = beds; this.depts = depts; this.prices = prices;
    }

    public record BedVO(Long id, Long wardId, String bedNo, String roomNo, String chargeItemCode, String chargeItemName,
                        String chargeItemNameEn, BigDecimal price, String genderLimit, String status, Long admissionId,
                        Integer sortNo, String remark) {}

    /** 床位费项目（费用类别 BED）及当前价格，供床位维护选择。 */
    public record BedItem(String code, String name, String nameEn, String unit, BigDecimal price) {}

    public List<BedItem> bedItems() {
        List<ChargeItem> l = chargeItems.activeByFeeCategory(BED_FEE);
        Map<String, Price> p = prices.pricesAt("CHARGE", l.stream().map(ChargeItem::getCode).toList(), LocalDateTime.now());
        return l.stream().map(c -> new BedItem(c.getCode(), c.getName(), c.getNameEn(), c.getUnit(),
                p.get(c.getCode()) == null ? null : p.get(c.getCode()).getUnitPrice())).toList();
    }

    public record BedForm(Long wardId, String bedNo, String roomNo, String chargeItemCode, String genderLimit, Integer sortNo, String remark) {}

    /** 批量新增：床号 fromNo～toNo（数字），同一房间号与床位费。 */
    public record BatchForm(Long wardId, int fromNo, int toNo, String roomNo, String chargeItemCode, String genderLimit) {}

    // ------------------------------------------------------------------ 查询

    public List<BedVO> list(Long wardId) {
        ward(wardId);
        return toVOs(beds.selectList(new LambdaQueryWrapper<Bed>().eq(Bed::getWardId, wardId)
                .orderByAsc(Bed::getSortNo).orderByAsc(Bed::getId)));
    }

    public Bed get(Long id) {
        Bed b = beds.selectById(id);
        if (b == null) throw BizException.notFound("bed");
        return b;
    }

    public Map<Long, Bed> mapByIds(Collection<Long> ids) {
        Map<Long, Bed> m = new HashMap<>();
        if (ids == null || ids.isEmpty()) return m;
        beds.selectByIds(ids).forEach(b -> m.put(b.getId(), b));
        return m;
    }

    List<BedVO> toVOs(List<Bed> rows) {
        Set<String> codes = new HashSet<>();
        rows.forEach(b -> codes.add(b.getChargeItemCode()));
        Map<String, PriceService.ItemInfo> items = codes.isEmpty() ? Map.of() : prices.items("CHARGE", codes);
        Map<String, Price> ps = prices.pricesAt("CHARGE", codes, LocalDateTime.now());
        return rows.stream().map(b -> {
            PriceService.ItemInfo i = items.get(b.getChargeItemCode());
            Price p = ps.get(b.getChargeItemCode());
            return new BedVO(b.getId(), b.getWardId(), b.getBedNo(), b.getRoomNo(), b.getChargeItemCode(), i == null ? null : i.name(),
                    i == null ? null : i.nameEn(), p == null ? null : p.getUnitPrice(), b.getGenderLimit(), b.getStatus(), b.getAdmissionId(),
                    b.getSortNo(), b.getRemark());
        }).toList();
    }

    // ------------------------------------------------------------------ 维护

    @Transactional
    public BedVO save(Long id, BedForm f) {
        Bed b = id == null ? new Bed() : get(id);
        Long wardId = id == null ? f.wardId() : b.getWardId();
        checkWardScope(ward(wardId).getId());
        String no = trim(f.bedNo());
        if (no == null || no.length() > 10) throw new BizException("ipd.bedNoInvalid");
        if (beds.exists(new LambdaQueryWrapper<Bed>().eq(Bed::getWardId, wardId).eq(Bed::getBedNo, no).ne(id != null, Bed::getId, id)))
            throw new BizException("ipd.bedNoExists", no);
        String item = checkBedItem(f.chargeItemCode());
        b.setWardId(wardId);
        b.setBedNo(no);
        b.setRoomNo(limit(trim(f.roomNo()), 10));
        b.setChargeItemCode(item);
        b.setGenderLimit(gender(f.genderLimit()));
        b.setSortNo(f.sortNo() == null ? nextSort(wardId) : f.sortNo());
        b.setRemark(limit(trim(f.remark()), 200));
        if (id == null) {
            b.setStatus(Bed.FREE);
            beds.insert(b);
        } else if (beds.updateById(b) != 1) throw new BizException("error.concurrentUpdate");
        return toVOs(List.of(get(b.getId()))).getFirst();
    }

    @Transactional
    public List<BedVO> batch(BatchForm f) {
        checkWardScope(ward(f.wardId()).getId());
        if (f.fromNo() < 1 || f.toNo() < f.fromNo() || f.toNo() - f.fromNo() >= 100 || f.toNo() > 9999) throw new BizException("ipd.bedRangeInvalid");
        String item = checkBedItem(f.chargeItemCode());
        int sort = nextSort(f.wardId());
        List<Bed> created = new ArrayList<>();
        for (int n = f.fromNo(); n <= f.toNo(); n++) {
            String no = String.valueOf(n);
            if (beds.exists(new LambdaQueryWrapper<Bed>().eq(Bed::getWardId, f.wardId()).eq(Bed::getBedNo, no)))
                throw new BizException("ipd.bedNoExists", no);
            Bed b = new Bed();
            b.setWardId(f.wardId());
            b.setBedNo(no);
            b.setRoomNo(limit(trim(f.roomNo()), 10));
            b.setChargeItemCode(item);
            b.setGenderLimit(gender(f.genderLimit()));
            b.setStatus(Bed.FREE);
            b.setSortNo(sort++);
            beds.insert(b);
            created.add(b);
        }
        return toVOs(created);
    }

    /** 停用 / 启用：占用中的床不能停用。 */
    @Transactional
    public BedVO setEnabled(Long id, boolean enabled) {
        Bed b = get(id);
        checkWardScope(b.getWardId());
        if (enabled) {
            if (Bed.DISABLED.equals(b.getStatus())) b.setStatus(Bed.FREE);
        } else {
            if (Bed.OCCUPIED.equals(b.getStatus())) throw new BizException("ipd.bedOccupied", b.getBedNo());
            b.setStatus(Bed.DISABLED);
        }
        if (beds.updateById(b) != 1) throw new BizException("error.concurrentUpdate");
        return toVOs(List.of(get(id))).getFirst();
    }

    // ------------------------------------------------------------------ 占床 / 释放（住院流程内部用）

    /** 占床：床须为该病区的空床、性别符合限制。并发抢床时只有一个成功。 */
    void occupy(Long bedId, Long wardId, Long admissionId, String patientGender) {
        Bed b = get(bedId);
        if (!b.getWardId().equals(wardId)) throw new BizException("ipd.bedNotInWard", b.getBedNo());
        if (!Bed.FREE.equals(b.getStatus())) throw new BizException("ipd.bedNotFree", b.getBedNo());
        if (b.getGenderLimit() != null && !b.getGenderLimit().equals(patientGender)) throw new BizException("ipd.bedGenderLimit", b.getBedNo());
        if (beds.occupy(bedId, admissionId) != 1) throw new BizException("ipd.bedNotFree", b.getBedNo());
    }

    void release(Long bedId, Long admissionId) {
        if (bedId != null) beds.release(bedId, admissionId);
    }

    // ------------------------------------------------------------------ 校验

    Dept ward(Long wardId) {
        if (wardId == null) throw new BizException("error.validation", "wardId");
        Dept d = depts.get(wardId);
        if (!WARD.equals(d.getUnitType())) throw new BizException("ipd.notWard", d.getName());
        return d;
    }

    /** 病区护士只能操作自己数据范围内的病区（无数据范围限制的账号不校验）。 */
    void checkWardScope(Long wardId) {
        SessionUser u = CurrentUser.getOrNull();
        if (u == null || u.scopeDeptIds() == null || u.scopeDeptIds().isEmpty()) return;
        if (!u.scopeDeptIds().contains(wardId)) throw new BizException("ipd.wardOutOfScope");
    }

    private String checkBedItem(String code) {
        String c = trim(code);
        if (c == null) throw new BizException("error.validation", "chargeItemCode");
        ChargeItem i = chargeItems.findByCode(c);
        if (i == null || i.getStatus() == null || i.getStatus() != 1) throw new BizException("catalog.codeNotFound", c);
        if (!BED_FEE.equals(i.getFeeCategory())) throw new BizException("ipd.notBedItem", i.getName());
        return c;
    }

    private int nextSort(Long wardId) {
        return beds.selectList(new LambdaQueryWrapper<Bed>().eq(Bed::getWardId, wardId).select(Bed::getSortNo))
                .stream().map(Bed::getSortNo).filter(Objects::nonNull).max(Integer::compare).orElse(0) + 1;
    }

    private static String gender(String g) {
        String v = trim(g);
        if (v == null) return null;
        if (!Set.of("1", "2").contains(v)) throw new BizException("error.validation", "genderLimit");
        return v;
    }

    static String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    static String limit(String s, int n) { return s == null || s.length() <= n ? s : s.substring(0, n); }
}

package com.his.catalog;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.CatalogServices.ClinicalItemService;
import com.his.common.exception.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** 诊疗项目的收费组成及当前合计价格。 */
@Service
public class ItemChargeService {
    private final CatalogMappers.ClinicalItemChargeMapper mapper;
    private final ClinicalItemService items;
    private final PriceService prices;

    public ItemChargeService(CatalogMappers.ClinicalItemChargeMapper mapper, ClinicalItemService items, PriceService prices) {
        this.mapper = mapper; this.items = items; this.prices = prices;
    }

    public record ChargeLine(String chargeType, String chargeCode, BigDecimal qty) {}

    public record ChargeLineVO(String chargeType, String chargeCode, String name, String nameEn, String unit,
                               BigDecimal qty, BigDecimal unitPrice, BigDecimal amount, int status) {}

    public List<ClinicalItemCharge> lines(String itemCode) {
        return mapper.selectList(new LambdaQueryWrapper<ClinicalItemCharge>().eq(ClinicalItemCharge::getItemCode, itemCode)
                .orderByAsc(ClinicalItemCharge::getSortNo));
    }

    /** 收费组成明细，带当前价格（无有效价格时单价为空）。 */
    public List<ChargeLineVO> detail(String itemCode) {
        List<ClinicalItemCharge> lines = lines(itemCode);
        LocalDateTime now = LocalDateTime.now();
        Map<String, List<String>> byType = lines.stream().collect(Collectors.groupingBy(ClinicalItemCharge::getChargeType,
                Collectors.mapping(ClinicalItemCharge::getChargeCode, Collectors.toList())));
        Map<String, Map<String, PriceService.ItemInfo>> infos = new HashMap<>();
        Map<String, Map<String, Price>> current = new HashMap<>();
        byType.forEach((t, codes) -> {
            infos.put(t, prices.items(t, codes));
            current.put(t, prices.pricesAt(t, codes, now));
        });
        List<ChargeLineVO> out = new ArrayList<>();
        for (ClinicalItemCharge l : lines) {
            PriceService.ItemInfo i = infos.get(l.getChargeType()).get(l.getChargeCode());
            Price p = current.get(l.getChargeType()).get(l.getChargeCode());
            out.add(new ChargeLineVO(l.getChargeType(), l.getChargeCode(), i == null ? null : i.name(), i == null ? null : i.nameEn(),
                    i == null ? null : i.unit(), l.getQty(), p == null ? null : p.getUnitPrice(),
                    p == null ? null : PriceCalc.amount(p.getUnitPrice(), l.getQty()), i == null ? 0 : i.status()));
        }
        return out;
    }

    public Map<String, Long> lineCounts(Collection<String> itemCodes) {
        if (itemCodes.isEmpty()) return Map.of();
        return mapper.selectList(new LambdaQueryWrapper<ClinicalItemCharge>().in(ClinicalItemCharge::getItemCode, itemCodes))
                .stream().collect(Collectors.groupingBy(ClinicalItemCharge::getItemCode, Collectors.counting()));
    }

    /** 列表展示用：多个诊疗项目的当前合计价；任一组成无有效价格则为空。 */
    public Map<String, BigDecimal> currentTotals(Collection<String> itemCodes) {
        if (itemCodes.isEmpty()) return Map.of();
        List<ClinicalItemCharge> all = mapper.selectList(new LambdaQueryWrapper<ClinicalItemCharge>()
                .in(ClinicalItemCharge::getItemCode, itemCodes));
        LocalDateTime now = LocalDateTime.now();
        Map<String, Map<String, Price>> current = new HashMap<>();
        all.stream().collect(Collectors.groupingBy(ClinicalItemCharge::getChargeType,
                        Collectors.mapping(ClinicalItemCharge::getChargeCode, Collectors.toSet())))
                .forEach((t, codes) -> current.put(t, prices.pricesAt(t, codes, now)));
        Map<String, BigDecimal> totals = new HashMap<>();
        Set<String> incomplete = new HashSet<>();
        for (ClinicalItemCharge l : all) {
            Price p = current.get(l.getChargeType()).get(l.getChargeCode());
            if (p == null) { incomplete.add(l.getItemCode()); continue; }
            totals.merge(l.getItemCode(), PriceCalc.amount(p.getUnitPrice(), l.getQty()), BigDecimal::add);
        }
        incomplete.forEach(totals::remove);
        return totals;
    }

    @Transactional
    public void replace(Long itemId, List<ChargeLine> lines) {
        ClinicalItem item = items.get(itemId);
        if (lines == null || lines.isEmpty()) throw new BizException("catalog.chargeRequired");
        Set<String> seen = new HashSet<>();
        for (ChargeLine l : lines) {
            if (!"CHARGE".equals(l.chargeType()) && !"MATERIAL".equals(l.chargeType())) throw new BizException("error.validation", "chargeType");
            if (l.qty() == null || l.qty().signum() <= 0 || !PriceCalc.scaleWithin(l.qty(), 4)) throw new BizException("error.validation", "qty");
            if (!seen.add(l.chargeType() + ":" + l.chargeCode())) throw new BizException("catalog.chargeDuplicate", l.chargeCode());
            prices.item(l.chargeType(), l.chargeCode());
        }
        mapper.delete(new LambdaQueryWrapper<ClinicalItemCharge>().eq(ClinicalItemCharge::getItemCode, item.getCode()));
        int i = 0;
        for (ChargeLine l : lines) {
            ClinicalItemCharge c = new ClinicalItemCharge();
            c.setItemCode(item.getCode());
            c.setChargeType(l.chargeType());
            c.setChargeCode(l.chargeCode());
            c.setQty(l.qty());
            c.setSortNo(++i);
            mapper.insert(c);
        }
    }
}

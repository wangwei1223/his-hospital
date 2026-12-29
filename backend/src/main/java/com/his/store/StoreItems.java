package com.his.store;

import com.his.catalog.CatalogServices;
import com.his.catalog.Price;
import com.his.catalog.PriceService;
import com.his.common.exception.BizException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 药品 / 耗材目录的统一视图（库房只读目录，通过目录模块的 Service 取）。 */
@Component
public class StoreItems {
    private final CatalogServices.DrugService drugs;
    private final CatalogServices.MaterialService materials;
    private final PriceService prices;

    public StoreItems(CatalogServices.DrugService drugs, CatalogServices.MaterialService materials, PriceService prices) {
        this.drugs = drugs; this.materials = materials; this.prices = prices;
    }

    public record Item(String kind, String code, String name, String nameEn, String pinyin, String spec, String manufacturer,
                       String unit, String packUnit, BigDecimal packQty, int qtyDecimals, int status) {
        public BigDecimal packFactor() { return packQty == null || packQty.signum() <= 0 ? BigDecimal.ONE : packQty; }
    }

    static void checkKind(String kind) {
        if (!StoreEntities.DRUG.equals(kind) && !StoreEntities.MATERIAL.equals(kind)) throw new BizException("error.validation", "itemKind");
    }

    public Map<String, Item> map(String kind, Collection<String> codes) {
        checkKind(kind);
        Map<String, Item> m = new HashMap<>();
        if (codes.isEmpty()) return m;
        if (StoreEntities.DRUG.equals(kind)) drugs.mapByCodes(codes).forEach((k, d) -> m.put(k, new Item(kind, k, d.getName(), d.getNameEn(), d.getPinyin(),
                d.getSpec(), d.getManufacturer(), d.getUnit(), d.getPackUnit(), d.getPackQty(), nz(d.getQtyDecimals()), nz(d.getStatus()))));
        else materials.mapByCodes(codes).forEach((k, d) -> m.put(k, new Item(kind, k, d.getName(), d.getNameEn(), d.getPinyin(),
                d.getSpec(), d.getManufacturer(), d.getUnit(), d.getPackUnit(), d.getPackQty(), nz(d.getQtyDecimals()), nz(d.getStatus()))));
        return m;
    }

    public Item require(String kind, String code) {
        Item i = code == null ? null : map(kind, List.of(code)).get(code);
        if (i == null) throw new BizException("catalog.codeNotFound", code);
        return i;
    }

    public List<Item> options(String kind, String keyword) {
        checkKind(kind);
        if (StoreEntities.DRUG.equals(kind)) return drugs.options(keyword, 20, null).stream().map(d -> new Item(kind, d.getCode(), d.getName(), d.getNameEn(),
                d.getPinyin(), d.getSpec(), d.getManufacturer(), d.getUnit(), d.getPackUnit(), d.getPackQty(), nz(d.getQtyDecimals()), nz(d.getStatus()))).toList();
        return materials.options(keyword, 20, null).stream().map(d -> new Item(kind, d.getCode(), d.getName(), d.getNameEn(),
                d.getPinyin(), d.getSpec(), d.getManufacturer(), d.getUnit(), d.getPackUnit(), d.getPackQty(), nz(d.getQtyDecimals()), nz(d.getStatus()))).toList();
    }

    /** 现行零售价（packPrice 包装价 / unitPrice 最小单位价）；没有有效价格的不在结果里。 */
    public Map<String, Price> retailPrices(String kind, Collection<String> codes) {
        if (codes.isEmpty()) return new HashMap<>();
        return prices.pricesAt(kind, codes, LocalDateTime.now());
    }

    /** 可计费的耗材编码（dict_material.billable = 1）。 */
    public Set<String> billableMaterials(Collection<String> codes) {
        Set<String> out = new HashSet<>();
        if (codes.isEmpty()) return out;
        materials.mapByCodes(codes).forEach((k, d) -> { if (Integer.valueOf(1).equals(d.getBillable())) out.add(k); });
        return out;
    }

    private static int nz(Integer v) { return v == null ? 0 : v; }
}

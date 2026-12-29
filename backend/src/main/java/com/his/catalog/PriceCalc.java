package com.his.catalog;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 计价口径（需求 5.4）：
 * 拆零单价 = 包装价 ÷ 每包装数量，按单价小数位四舍五入；
 * 行金额 = 单价 × 数量，保留 2 位小数四舍五入（逐行舍入，不按合计舍入）。
 */
public final class PriceCalc {
    private PriceCalc() {}

    public static BigDecimal unitFromPack(BigDecimal packPrice, BigDecimal packQty, int priceDecimals) {
        return packPrice.divide(packQty, priceDecimals, RoundingMode.HALF_UP);
    }

    public static BigDecimal amount(BigDecimal unitPrice, BigDecimal qty) {
        return unitPrice.multiply(qty).setScale(2, RoundingMode.HALF_UP);
    }

    /** 数量必须大于 0 且小数位不超过允许精度。 */
    public static boolean qtyAllowed(BigDecimal qty, int qtyDecimals) {
        return qty != null && qty.signum() > 0 && Math.max(qty.stripTrailingZeros().scale(), 0) <= qtyDecimals;
    }

    public static boolean scaleWithin(BigDecimal v, int decimals) {
        return v == null || Math.max(v.stripTrailingZeros().scale(), 0) <= decimals;
    }

    /** 院内价高于医保支付标准的部分由患者自付（按行计算，保留 2 位）。 */
    public static BigDecimal selfPayExcess(BigDecimal unitPrice, BigDecimal insurancePrice, BigDecimal qty) {
        if (insurancePrice == null || unitPrice.compareTo(insurancePrice) <= 0) return BigDecimal.ZERO.setScale(2);
        return unitPrice.subtract(insurancePrice).multiply(qty).setScale(2, RoundingMode.HALF_UP);
    }
}

package com.his.catalog;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class PriceCalcTest {

    /** 逐条核对演示药品、耗材的 26 条拆零样例：拆零单价、单行应收金额、数量精度。 */
    @Test
    void splitPricingSamples() throws Exception {
        List<String> rows;
        try (var r = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/split-pricing-samples.csv")), StandardCharsets.UTF_8))) {
            rows = r.lines().filter(l -> !l.startsWith("#") && !l.startsWith("code,") && !l.isBlank()).toList();
        }
        assertEquals(26, rows.size());
        for (String line : rows) {
            String[] c = line.split(",");
            BigDecimal packQty = new BigDecimal(c[1]), packPrice = new BigDecimal(c[2]);
            int priceDecimals = Integer.parseInt(c[3]), qtyDecimals = Integer.parseInt(c[4]);
            BigDecimal expectedUnit = new BigDecimal(c[5]), qty = new BigDecimal(c[6]), expectedAmount = new BigDecimal(c[7]);

            BigDecimal unit = PriceCalc.unitFromPack(packPrice, packQty, priceDecimals);
            assertEquals(0, unit.compareTo(expectedUnit), c[0] + " " + c[8] + " unit " + unit);
            BigDecimal amount = PriceCalc.amount(unit, qty);
            assertEquals(0, amount.compareTo(expectedAmount), c[0] + " " + c[8] + " amount " + amount);
            assertTrue(PriceCalc.qtyAllowed(qty, qtyDecimals), c[0] + " qty precision");
        }
    }

    @Test
    void quantityPrecision() {
        assertTrue(PriceCalc.qtyAllowed(new BigDecimal("3"), 0));
        assertTrue(PriceCalc.qtyAllowed(new BigDecimal("3.00"), 0));
        assertFalse(PriceCalc.qtyAllowed(new BigDecimal("2.5"), 0));
        assertTrue(PriceCalc.qtyAllowed(new BigDecimal("0.35"), 2));
        assertFalse(PriceCalc.qtyAllowed(new BigDecimal("0.355"), 2));
        assertFalse(PriceCalc.qtyAllowed(BigDecimal.ZERO, 2));
        assertFalse(PriceCalc.qtyAllowed(new BigDecimal("-1"), 2));
    }

    @Test
    void roundingBoundaryAndSelfPay() {
        // 2.225 × 1 → 2.23（四舍五入，非银行家舍入）
        assertEquals(new BigDecimal("2.23"), PriceCalc.amount(new BigDecimal("2.2250"), BigDecimal.ONE));
        // 院内价 12，医保支付标准 10，数量 3：患者自付差价 6.00
        assertEquals(new BigDecimal("6.00"), PriceCalc.selfPayExcess(new BigDecimal("12"), new BigDecimal("10"), new BigDecimal("3")));
        assertEquals(new BigDecimal("0.00"), PriceCalc.selfPayExcess(new BigDecimal("8"), new BigDecimal("10"), new BigDecimal("3")));
        assertEquals(new BigDecimal("0.00"), PriceCalc.selfPayExcess(new BigDecimal("8"), null, new BigDecimal("3")));
    }
}

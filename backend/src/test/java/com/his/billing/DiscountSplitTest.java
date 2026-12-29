package com.his.billing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 优惠按明细金额比例分摊：各份之和等于优惠总额，尾差放在金额最大的明细上。 */
class DiscountSplitTest {
    private static BigDecimal b(String s) { return new BigDecimal(s); }

    private static BigDecimal sum(BigDecimal[] a) { return Arrays.stream(a).reduce(BigDecimal.ZERO, BigDecimal::add); }

    @Test
    void sumsExactlyWithRemainderOnLargest() {
        List<BigDecimal> w = List.of(b("10.00"), b("10.00"), b("10.00"));
        BigDecimal[] p = BillingStatsService.split(b("1.00"), w, b("30.00"));
        assertEquals(0, sum(p).compareTo(b("1.00")));
        assertEquals(b("0.34"), p[0]);
        assertEquals(b("0.33"), p[1]);
    }

    @Test
    void proportional() {
        BigDecimal[] p = BillingStatsService.split(b("2.25"), List.of(b("40.00"), b("5.00")), b("45.00"));
        assertEquals(b("2.00"), p[0]);
        assertEquals(b("0.25"), p[1]);
    }

    @Test
    void negativeRefundDiscount() {
        BigDecimal[] p = BillingStatsService.split(b("-0.22"), List.of(b("-4.50")), b("-4.50"));
        assertEquals(b("-0.22"), p[0]);
    }

    @Test
    void zeroDiscountOrZeroBase() {
        BigDecimal[] p = BillingStatsService.split(BigDecimal.ZERO, List.of(b("1.00"), b("2.00")), b("3.00"));
        assertEquals(0, sum(p).signum());
        BigDecimal[] q = BillingStatsService.split(b("0.50"), List.of(b("0.00"), b("0.00")), b("0.00"));
        assertEquals(0, sum(q).compareTo(b("0.50")));
    }
}

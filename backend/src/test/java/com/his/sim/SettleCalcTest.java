package com.his.sim;

import com.his.sim.insurance.SettleCalc;
import com.his.sim.insurance.SettleCalc.*;
import com.his.sim.payment.PaymentSimulatorAccess;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SettleCalcTest {
    private static BigDecimal d(String s) { return new BigDecimal(s); }
    private static final Params EMP = new Params(d("200"), d("0.70"), d("3000"));

    @Test
    void splitsByLevelSelfpayRatioAndPriceLimit() {
        // 丙类：全自费
        assertEquals(new LineSplit(d("50.00"), d("0.00"), d("0.00"), d("0.00")), SettleCalc.split(new Line(d("50"), d("1"), d("50"), "03", d("1"), null)));
        // 乙类 10%：先自付 10%
        assertEquals(new LineSplit(d("0.00"), d("0.00"), d("10.00"), d("90.00")), SettleCalc.split(new Line(d("100"), d("2"), d("50"), "02", d("0.10"), null)));
        // 超限价：单价 9.25 限价 8，数量 2 → 超限 2.50；余下 16.00 按乙类 20% 先自付 3.20
        assertEquals(new LineSplit(d("0.00"), d("2.50"), d("3.20"), d("12.80")), SettleCalc.split(new Line(d("18.50"), d("2"), d("9.25"), "02", d("0.20"), d("8"))));
        // 目录外（无等级）按丙类
        assertEquals(d("12.00"), SettleCalc.split(new Line(d("12"), d("1"), d("12"), null, null, null)).fulamtOwnpay());
    }

    @Test
    void appliesDeductibleRatioAccountAndCash() {
        LineSplit a = new LineSplit(d("0.00"), d("0.00"), d("0.00"), d("500.00"));
        LineSplit c = new LineSplit(d("30.00"), d("0.00"), d("0.00"), d("0.00"));
        Result r = SettleCalc.settle(List.of(a, c), List.of(d("500"), d("30")), EMP, new State(d("0"), d("0"), d("100")), true);
        // 起付线 200，剩余 300 × 70% = 210 统筹
        assertEquals(d("530.00"), r.medfee());
        assertEquals(d("200.00"), r.dedc());
        assertEquals(d("210.00"), r.hifp());
        assertEquals(d("90.00"), r.poolPropSelfpay());
        assertEquals(d("320.00"), r.psnPart());
        assertEquals(d("100.00"), r.acct());
        assertEquals(d("220.00"), r.cash());
        assertEquals(r.medfee(), r.fund().add(r.acct()).add(r.cash()));
    }

    @Test
    void respectsAccumulatedDeductibleAndAnnualCap() {
        LineSplit a = new LineSplit(d("0.00"), d("0.00"), d("0.00"), d("1000.00"));
        // 起付线已付满，统筹年度已用 2900，只剩 100
        Result r = SettleCalc.settle(List.of(a), List.of(d("1000")), EMP, new State(d("200"), d("2900"), d("0")), true);
        assertEquals(d("0.00"), r.dedc());
        assertEquals(d("100.00"), r.hifp());
        assertEquals(d("900.00"), r.cash());
        // 不使用个人账户
        Result r2 = SettleCalc.settle(List.of(a), List.of(d("1000")), EMP, new State(d("0"), d("0"), d("5000")), false);
        assertEquals(d("0.00"), r2.acct());
        assertEquals(d("560.00"), r2.hifp());
    }

    @Test
    void recognisesAuthCodeChannels() {
        assertEquals("WECHAT", PaymentSimulatorAccess.channel("134567890123456789"));
        assertEquals("ALIPAY", PaymentSimulatorAccess.channel("2812345678901234"));
        assertEquals("UNIONPAY", PaymentSimulatorAccess.channel("6212345678901234567"));
        assertNull(PaymentSimulatorAccess.channel("99123456789012345678"));
        assertNull(PaymentSimulatorAccess.channel("abc"));
    }
}

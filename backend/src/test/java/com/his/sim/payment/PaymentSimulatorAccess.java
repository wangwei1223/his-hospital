package com.his.sim.payment;

/** 测试辅助：访问包内可见的付款码识别。 */
public final class PaymentSimulatorAccess {
    private PaymentSimulatorAccess() {}
    public static String channel(String code) { return PaymentSimulator.channelOf(code); }
}

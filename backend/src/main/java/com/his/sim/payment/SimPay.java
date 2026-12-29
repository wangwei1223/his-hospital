package com.his.sim.payment;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;

/** 支付模拟服务的订单与退款（模拟"支付平台"自己的库）。金额单位：分。 */
public final class SimPay {
    private SimPay() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sim_pay_order")
    public static class Order extends BaseEntity {
        private String mchId;
        private String outTradeNo;
        private String tradeNo;
        /** NATIVE 扫码 / MICROPAY 付款码 */
        private String tradeType;
        private String channel;
        private Long totalFee;
        private Long refundFeeTotal;
        private String body;
        private String state;
        private String errCode;
        private LocalDateTime expireAt;
        private LocalDateTime paidAt;
        /** 通知状态：NONE / PENDING / SUCCESS / FAILED */
        private String notifyStatus;
        private Integer notifyCount;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sim_pay_refund")
    public static class Refund extends BaseEntity {
        private String outTradeNo;
        private String outRefundNo;
        private String refundId;
        private Long refundFee;
        private String reason;
        private String status;
        private LocalDateTime refundedAt;
    }

    @Mapper public interface OrderMapper extends BaseMapper<Order> {}
    @Mapper public interface RefundMapper extends BaseMapper<Refund> {}
}

package com.his.billing;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 支付明细：医保基金、个人账户、现金、移动支付；退费为负数。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("bil_payment")
public class Payment extends BaseEntity {
    public static final String CASH = "CASH", MOBILE = "MOBILE", INS_FUND = "INS_FUND", INS_ACCT = "INS_ACCT";
    /** 出院结算时冲抵的预交金（不是实际收付款；负数表示退回押金账户）。 */
    public static final String DEPOSIT = "DEPOSIT";
    public static final String NATIVE = "NATIVE", MICROPAY = "MICROPAY";
    public static final String PENDING = "PENDING", SUCCESS = "SUCCESS", FAILED = "FAILED", CLOSED = "CLOSED";

    private Long settlementId;
    private String method;
    private BigDecimal amount;
    private BigDecimal received;
    private BigDecimal changeAmount;
    private String payMode;
    private String outTradeNo;
    private String tradeNo;
    private String channel;
    private String codeUrl;
    private LocalDateTime expireAt;
    private String outRefundNo;
    private String status;
    private LocalDateTime paidAt;
    private String errorMsg;
}

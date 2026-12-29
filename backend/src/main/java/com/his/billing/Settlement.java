package com.his.billing;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 结算单。收费为 CHARGE（金额为正）；退费另生成 REFUND 单（金额为负），日结按收费员汇总两类单据。
 * 金额关系：totalAmount = fundPay + acctPay + selfPay + discountAmount。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("bil_settlement")
public class Settlement extends BaseEntity {
    public static final String CHARGE = "CHARGE", REFUND = "REFUND";
    public static final String SELF = "SELF", INSURANCE = "INSURANCE";
    /** SETTLING：正在调用医保结算（防止两个请求同时结算同一张单）。 */
    public static final String PENDING = "PENDING", SETTLING = "SETTLING", SETTLED = "SETTLED", CANCELLED = "CANCELLED", REFUNDING = "REFUNDING", REFUNDED = "REFUNDED";
    /** 部分项目已退费（其余项目仍有效，可继续退）。 */
    public static final String PARTIAL = "PARTIAL";

    private String settleNo;
    private String kind;
    private Long origSettlementId;
    private Long patientId;
    private Long visitId;
    private String bizType;
    private String settleType;
    private String status;
    private BigDecimal totalAmount;
    private BigDecimal fundPay;
    private BigDecimal acctPay;
    private BigDecimal selfPay;
    private BigDecimal discountAmount;
    private Long cashierId;
    private String cashierName;
    private LocalDateTime settledAt;
    private String insPsnNo;
    private String insInsutype;
    private String insMdtrtId;
    private String insCertType;
    private String insCertNoEnc;
    private String insChrgBchno;
    private String insSetlId;
    private Long dailyCloseId;
    private String remark;
    private java.math.BigDecimal discountRate;
    private Long discountAuthId;
    private String discountAuthName;
    private String discountReason;
    private Long refundRequestId;
}

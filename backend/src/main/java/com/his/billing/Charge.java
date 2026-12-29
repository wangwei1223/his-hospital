package com.his.billing;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 费用明细（一行收费）。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("bil_charge")
public class Charge extends BaseEntity {
    public static final String UNPAID = "UNPAID", PAID = "PAID", REFUNDED = "REFUNDED", CANCELLED = "CANCELLED";

    private Long patientId;
    private Long visitId;
    private Long settlementId;
    private Long refundSettlementId;
    /** REGISTER 挂号；后续 PRESCRIPTION / EXAM / TREATMENT */
    private String sourceType;
    private Long sourceId;
    /** 来源明细（处方明细 ID），退药、退费按行对应。 */
    private Long sourceItemId;
    /** CHARGE / DRUG / MATERIAL */
    private String itemType;
    private String itemCode;
    private String itemName;
    private String spec;
    private String unit;
    private BigDecimal qty;
    private BigDecimal unitPrice;
    private BigDecimal amount;
    private String feeCategory;
    private Long priceId;
    private Long orderDeptId;
    private Long execDeptId;
    private Long doctorId;
    private LocalDateTime chargeTime;
    private String status;
    /** 冲账行：被冲的原明细（病区按明细部分冲账）。 */
    private Long origChargeId;
    /** 病区补记的备注 / 冲账原因。 */
    private String remark;
    /** 病区补记、冲账的操作人。 */
    private String operatorName;
}

package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import com.his.common.entity.BaseEntity;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 价格。生效时间当刻起使用，失效时间当刻起停用；已审批价格不可修改。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_price")
public class Price extends BaseEntity {
    /** CHARGE / DRUG / MATERIAL */
    private String itemType;
    private String itemCode;
    private String priceVersion;
    private BigDecimal packPrice;
    private BigDecimal unitPrice;
    private BigDecimal insurancePrice;
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
    /** 1：审批通过即生效（提交时未指定生效时间），审批时把生效时间改为审批时刻。 */
    private Integer effectiveOnApproval;
    /** PENDING / APPROVED / REJECTED / VOID */
    private String status;
    private String reason;
    private Long submittedBy;
    private LocalDateTime submittedAt;
    private Long reviewedBy;
    private LocalDateTime reviewedAt;
    private String reviewComment;
}

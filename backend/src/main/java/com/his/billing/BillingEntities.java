package com.his.billing;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 发票、退费申请、日结。 */
public final class BillingEntities {
    private BillingEntities() {}

    /** 数电发票（蓝票 / 红票）。 */
    @Data
    @EqualsAndHashCode(callSuper = true)
    @TableName("bil_invoice")
    public static class Invoice extends BaseEntity {
        public static final String BLUE = "BLUE", RED = "RED";
        public static final String PENDING = "PENDING", ISSUED = "ISSUED", FAILED = "FAILED", REDDED = "RED", VOID = "VOID";
        private Long settlementId;
        private Long patientId;
        private String invoiceType;
        private String requestNo;
        private Long origInvoiceId;
        private String invoiceNo;
        private String status;
        private BigDecimal totalAmount;
        private BigDecimal taxAmount;
        private String buyerType;
        private String buyerName;
        private LocalDateTime issuedAt;
        private String fileUrl;
        private String errorMsg;
        private Integer retryCount;
        private String redReason;
    }

    /** 退费申请。 */
    @Data
    @EqualsAndHashCode(callSuper = true)
    @TableName("bil_refund_request")
    public static class RefundRequest extends BaseEntity {
        public static final String PENDING = "PENDING", APPROVED = "APPROVED", REJECTED = "REJECTED", DONE = "DONE", CANCELLED = "CANCELLED";
        private String requestNo;
        private Long settlementId;
        private Long patientId;
        private Long visitId;
        private BigDecimal amount;
        private String reason;
        private String status;
        private Long applicantId;
        private String applicantName;
        private Long approverId;
        private String approverName;
        private LocalDateTime approvedAt;
        private String approveComment;
        private Long refundSettlementId;
        private LocalDateTime doneAt;
    }

    @Data
    @EqualsAndHashCode(callSuper = true)
    @TableName("bil_refund_request_item")
    public static class RefundRequestItem extends BaseEntity {
        private Long requestId;
        private Long chargeId;
        private BigDecimal amount;
    }

    /** 收费日结单。 */
    @Data
    @EqualsAndHashCode(callSuper = true)
    @TableName("bil_daily_close")
    public static class DailyClose extends BaseEntity {
        public static final String SUBMITTED = "SUBMITTED", CONFIRMED = "CONFIRMED";
        private String closeNo;
        private Long cashierId;
        private String cashierName;
        private LocalDateTime startAt;
        private LocalDateTime endAt;
        private Integer chargeCount;
        private Integer refundCount;
        private BigDecimal totalAmount;
        private BigDecimal discountAmount;
        private BigDecimal fundPay;
        private BigDecimal acctPay;
        private BigDecimal cashAmount;
        private BigDecimal mobileAmount;
        private BigDecimal cashHanded;
        private BigDecimal cashDiff;
        private Integer invoiceCount;
        private Integer redCount;
        private String detail;
        private String status;
        private Long confirmedBy;
        private String confirmedName;
        private LocalDateTime confirmedAt;
        private String remark;
    }

    /** 出院结算撤销申请（住院处申请、财务审批、住院处执行）。 */
    @Data
    @EqualsAndHashCode(callSuper = true)
    @TableName("bil_ip_undo")
    public static class IpUndo extends BaseEntity {
        public static final String PENDING = "PENDING", APPROVED = "APPROVED", REJECTED = "REJECTED", DONE = "DONE", CANCELLED = "CANCELLED";
        private String requestNo;
        private Long settlementId;
        private Long visitId;
        private Long patientId;
        private BigDecimal amount;
        private String reason;
        private String status;
        private Long applicantId;
        private String applicantName;
        private Long approverId;
        private String approverName;
        private LocalDateTime approvedAt;
        private String approveComment;
        private Long refundSettlementId;
        private Long doneBy;
        private String doneName;
        private LocalDateTime doneAt;
    }
}

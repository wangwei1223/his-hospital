package com.his.pharmacy;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 药房库存、库存流水、入库/盘点单、处方调配任务、退药单。库存一律按药品最小单位计。 */
public final class PharmacyEntities {
    private PharmacyEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_stock")
    public static class Stock extends BaseEntity {
        private Long pharmacyId;
        private String drugCode;
        private BigDecimal qty;
        private String location;
        private BigDecimal lowLimit;
    }

    /** 药房批次：同一药房、药品、批号、进价为一行；各批次之和 = pha_stock.qty。期初批次批号为 INIT。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_stock_lot")
    public static class StockLot extends BaseEntity {
        public static final String INIT_BATCH = "INIT";
        public static final String SRC_INIT = "INIT", SRC_STORE = "STORE";
        private Long pharmacyId;
        private String drugCode;
        private String batchNo;
        private LocalDate expiryDate;
        private LocalDate produceDate;
        private BigDecimal costPrice;
        private BigDecimal qty;
        private Long supplierId;
        private String source;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_stock_log")
    public static class StockLog extends BaseEntity {
        public static final String INIT = "INIT", IN = "IN", IMPORT = "IMPORT", CHECK = "CHECK", DISPENSE = "DISPENSE", RETURN = "RETURN";
        /** 库房调入 / 退库出 / 退库被拒收退回 */
        public static final String STORE_IN = "STORE_IN", STORE_RET = "STORE_RET", RET_BACK = "RET_BACK";
        /** 应急期间发出的药，网络恢复回传入账时补扣（ref_type EMG，ref_id 为应急收费明细）。 */
        public static final String EMG_DISPENSE = "EMG_DISPENSE";
        private Long pharmacyId;
        private Long lotId;
        private String batchNo;
        private String drugCode;
        private String changeType;
        private BigDecimal qtyChange;
        private BigDecimal qtyAfter;
        private String refType;
        private Long refId;
        private String refNo;
        private String remark;
        private Long itemId;
        private String operatorName;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_stock_doc")
    public static class StockDoc extends BaseEntity {
        public static final String IN = "IN", CHECK = "CHECK";
        private String docNo;
        private String docType;
        private Long pharmacyId;
        private Integer itemCount;
        private String supplier;
        private String remark;
        private String operatorName;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_stock_doc_item")
    public static class StockDocItem extends BaseEntity {
        private Long docId;
        private String drugCode;
        private String drugName;
        private String spec;
        private String unit;
        private BigDecimal bookQty;
        private BigDecimal actualQty;
        private BigDecimal qty;
        private BigDecimal qtyAfter;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_rx_task")
    public static class RxTask extends BaseEntity {
        public static final String PENDING = "PENDING", APPROVED = "APPROVED", REJECTED = "REJECTED";
        public static final String ACTIVE = "ACTIVE", DISPENSED = "DISPENSED", CLOSED = "CLOSED";
        public static final String CLOSE_CANCELLED = "CANCELLED", CLOSE_REJECTED = "REJECTED", CLOSE_EXPIRED = "EXPIRED",
                CLOSE_REFUNDED = "REFUNDED", CLOSE_RETURNED = "RETURNED";
        private Long rxId;
        private String rxNo;
        private String rxKind;
        private Long pharmacyId;
        private Long patientId;
        private Long visitId;
        private Long deptId;
        private Long doctorId;
        private String doctorName;
        private LocalDate rxDate;
        private String reviewStatus;
        private String reviewComment;
        private Long reviewerId;
        private String reviewerName;
        private LocalDateTime reviewedAt;
        private String status;
        private String closeReason;
        private String preparedName;
        private LocalDateTime preparedAt;
        private Long dispensedBy;
        private String dispensedName;
        private LocalDateTime dispensedAt;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_rx_task_item")
    public static class RxTaskItem extends BaseEntity {
        public static final String RESERVED = "RESERVED", RELEASED = "RELEASED", DISPENSED = "DISPENSED", RETURNED = "RETURNED";
        private Long taskId;
        private Long pharmacyId;
        private Long rxItemId;
        private String drugCode;
        private String drugName;
        private String spec;
        private String unit;
        private BigDecimal qty;
        private String status;
        private LocalDateTime dispensedAt;
        private Long returnId;
        private LocalDateTime returnedAt;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_return")
    public static class DrugReturn extends BaseEntity {
        private String returnNo;
        private Long taskId;
        private Long pharmacyId;
        private Long patientId;
        private String reason;
        private Integer itemCount;
        private BigDecimal amount;
        private String refundRequestIds;
        private String operatorName;
    }
}

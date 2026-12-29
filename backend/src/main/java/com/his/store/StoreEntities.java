package com.his.store;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 库房（药库 / 物资库）：供应商、批次库存、库房单据、库存流水。数量一律按最小单位。 */
public final class StoreEntities {
    private StoreEntities() {}

    public static final String DRUG = "DRUG", MATERIAL = "MATERIAL", BOTH = "BOTH";
    /** 无批号耗材的批号占位。 */
    public static final String NO_BATCH = "-";

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_supplier")
    public static class Supplier extends BaseEntity {
        private String code;
        private String name;
        private String pinyin;
        private String kind;
        private String creditCode;
        private String licenseNo;
        private LocalDate licenseExpiry;
        private String contact;
        private String phone;
        private String address;
        private Integer status;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_stock")
    public static class Stock extends BaseEntity {
        private Long storeId;
        private String itemKind;
        private String itemCode;
        private String batchNo;
        private LocalDate expiryDate;
        private LocalDate produceDate;
        private BigDecimal costPrice;
        private BigDecimal qty;
        private Long supplierId;
        private String location;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_doc")
    public static class Doc extends BaseEntity {
        public static final String IN = "IN", OUT = "OUT", RET = "RET", SRET = "SRET", LOSS = "LOSS", DOUT = "DOUT", DRET = "DRET";
        public static final String DRAFT = "DRAFT", SUBMITTED = "SUBMITTED", REVIEWED = "REVIEWED", CANCELLED = "CANCELLED",
                RECEIVED = "RECEIVED", REFUSED = "REFUSED";
        private String docNo;
        private String docType;
        private Long storeId;
        private String itemKind;
        private Long supplierId;
        private String supplierName;
        private Long targetDeptId;
        private String invoiceNo;
        private LocalDate invoiceDate;
        private Integer itemCount;
        private BigDecimal costAmount;
        private BigDecimal retailAmount;
        private String status;
        private String remark;
        private Long makerId;
        private String makerName;
        private LocalDateTime submittedAt;
        private Long reviewerId;
        private String reviewerName;
        private LocalDateTime reviewedAt;
        private String rejectReason;
        private String cancelReason;
        private Long reqId;
        private String reasonCode;
        private Long receiverId;
        private String receiverName;
        private LocalDateTime receivedAt;
        private String refuseReason;
        private Long planId;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_doc_item")
    public static class DocItem extends BaseEntity {
        private Long docId;
        private Integer lineNo;
        private String itemKind;
        private String itemCode;
        private String itemName;
        private String spec;
        private String manufacturer;
        private String unit;
        private String packUnit;
        private BigDecimal packQty;
        /** PACK / BASE */
        private String unitType;
        private BigDecimal qty;
        private BigDecimal baseQty;
        private String batchNo;
        private LocalDate produceDate;
        private LocalDate expiryDate;
        private BigDecimal costPrice;
        private BigDecimal baseCost;
        private BigDecimal costAmount;
        private BigDecimal retailPrice;
        private BigDecimal retailAmount;
        private Long stockId;
        private String remark;
        private Long reqItemId;
        private Long srcLotId;
        /** DRET：对应的科室领用出库明细 */
        private Long srcItemId;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_stock_log")
    public static class StockLog extends BaseEntity {
        /** 采购入库 / 出库到药房 / 药房拒收退回 / 药房退库 / 退供应商 / 报损 / 盘点 / 科室领用 / 科室拒收退回 / 科室退库 */
        public static final String IN = "IN", OUT = "OUT", OUT_BACK = "OUT_BACK", RET = "RET", SRET = "SRET", LOSS = "LOSS", CHECK = "CHECK",
                DOUT = "DOUT", DOUT_BACK = "DOUT_BACK", DRET = "DRET";
        private Long storeId;
        private Long stockId;
        private String itemKind;
        private String itemCode;
        private String batchNo;
        private String changeType;
        private BigDecimal qtyChange;
        private BigDecimal qtyAfter;
        private BigDecimal costPrice;
        private String refType;
        private Long refId;
        private String refNo;
        private String remark;
        private String operatorName;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_req")
    public static class Req extends BaseEntity {
        public static final String DRAFT = "DRAFT", SUBMITTED = "SUBMITTED", PARTIAL = "PARTIAL", DONE = "DONE", CLOSED = "CLOSED", CANCELLED = "CANCELLED";
        private String reqNo;
        private Long storeId;
        private Long pharmacyId;
        private String status;
        private Integer itemCount;
        private String remark;
        private Long makerId;
        private String makerName;
        private LocalDateTime submittedAt;
        private String closedName;
        private LocalDateTime closedAt;
        private String closeReason;
        private String cancelReason;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_req_item")
    public static class ReqItem extends BaseEntity {
        private Long reqId;
        private Integer lineNo;
        private String drugCode;
        private String drugName;
        private String spec;
        private String unit;
        private String packUnit;
        private BigDecimal packQty;
        private String unitType;
        private BigDecimal qty;
        private BigDecimal baseQty;
        private BigDecimal issuedQty;
        private String remark;
    }

    /** 科室申领单（科室 → 物资库）。状态同药房请领单。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_dreq")
    public static class DeptReq extends BaseEntity {
        private String reqNo;
        private Long storeId;
        private Long deptId;
        private String itemKind;
        private String status;
        private Integer itemCount;
        private String remark;
        private Long makerId;
        private String makerName;
        private LocalDateTime submittedAt;
        private String closedName;
        private LocalDateTime closedAt;
        private String closeReason;
        private String cancelReason;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_dreq_item")
    public static class DeptReqItem extends BaseEntity {
        private Long reqId;
        private Integer lineNo;
        private String itemCode;
        private String itemName;
        private String spec;
        private String unit;
        private String packUnit;
        private BigDecimal packQty;
        private String unitType;
        private BigDecimal qty;
        private BigDecimal baseQty;
        private BigDecimal issuedQty;
        private String remark;
    }

    /** 盘点单：药库（dept_kind STORE）与药房（PHARMACY）共用。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_check")
    public static class Check extends BaseEntity {
        public static final String STORE = "STORE", PHARMACY = "PHARMACY";
        public static final String ALL = "ALL", PART = "PART";
        public static final String DRAFT = "DRAFT", SUBMITTED = "SUBMITTED", REVIEWED = "REVIEWED", CANCELLED = "CANCELLED";
        private String checkNo;
        private String deptKind;
        private Long deptId;
        private String itemKind;
        private String scope;
        private String status;
        private Integer itemCount;
        private Integer countedCount;
        private Integer diffCount;
        private BigDecimal gainCost;
        private BigDecimal lossCost;
        private BigDecimal gainRetail;
        private BigDecimal lossRetail;
        private String remark;
        private Long makerId;
        private String makerName;
        private LocalDateTime submittedAt;
        private Long reviewerId;
        private String reviewerName;
        private LocalDateTime reviewedAt;
        private String rejectReason;
        private String cancelReason;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_check_item")
    public static class CheckItem extends BaseEntity {
        private Long checkId;
        private Integer lineNo;
        private Long lotId;
        private String itemCode;
        private String itemName;
        private String spec;
        private String manufacturer;
        private String unit;
        private String packUnit;
        private BigDecimal packQty;
        private String batchNo;
        private LocalDate expiryDate;
        private String location;
        private BigDecimal costPrice;
        private BigDecimal retailPrice;
        private BigDecimal bookQty;
        private BigDecimal actualQty;
        private BigDecimal diffQty;
        private BigDecimal costAmount;
        private BigDecimal retailAmount;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_item_limit")
    public static class ItemLimit extends BaseEntity {
        private Long storeId;
        private String itemKind;
        private String itemCode;
        private BigDecimal lowLimit;
        private BigDecimal highLimit;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_plan")
    public static class Plan extends BaseEntity {
        public static final String DRAFT = "DRAFT", SUBMITTED = "SUBMITTED", REVIEWED = "REVIEWED", DONE = "DONE", CLOSED = "CLOSED", CANCELLED = "CANCELLED";
        private String planNo;
        private Long storeId;
        private String itemKind;
        private String status;
        private Integer itemCount;
        private BigDecimal estAmount;
        private String remark;
        private Long makerId;
        private String makerName;
        private LocalDateTime submittedAt;
        private Long reviewerId;
        private String reviewerName;
        private LocalDateTime reviewedAt;
        private String rejectReason;
        private String cancelReason;
        private String closedName;
        private LocalDateTime closedAt;
        private String closeReason;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_plan_item")
    public static class PlanItem extends BaseEntity {
        private Long planId;
        private Integer lineNo;
        private String itemCode;
        private String itemName;
        private String spec;
        private String manufacturer;
        private String unit;
        private String packUnit;
        private BigDecimal packQty;
        private String unitType;
        private BigDecimal qty;
        private BigDecimal baseQty;
        private BigDecimal estPrice;
        private BigDecimal estAmount;
        private Long supplierId;
        private String supplierName;
        private BigDecimal stockQty;
        private BigDecimal onOrderQty;
        private BigDecimal demandQty;
        private BigDecimal lowLimit;
        private BigDecimal highLimit;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_price_adj")
    public static class PriceAdj extends BaseEntity {
        private Long priceId;
        private String itemKind;
        private String itemCode;
        private String itemName;
        private String spec;
        private String unit;
        private BigDecimal oldPrice;
        private BigDecimal newPrice;
        private LocalDateTime effectiveAt;
        private BigDecimal totalQty;
        private BigDecimal amount;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sto_price_adj_item")
    public static class PriceAdjItem extends BaseEntity {
        private Long adjId;
        private String deptKind;
        private Long deptId;
        private BigDecimal qty;
        private BigDecimal amount;
    }
}

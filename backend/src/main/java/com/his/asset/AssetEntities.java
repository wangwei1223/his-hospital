package com.his.asset;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 设备资产：类别、卡片、变动记录、维修单、报废申请、折旧明细与计提日志。 */
public final class AssetEntities {
    private AssetEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("eqp_category")
    public static class Category extends BaseEntity {
        private String code;
        private String name;
        private String nameEn;
        private Integer lifeYears;
        private BigDecimal residualRate;
        private Integer sortNo;
        private Integer status;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("eqp_asset")
    public static class Asset extends BaseEntity {
        public static final String IDLE = "IDLE", IN_USE = "IN_USE", SCRAPPED = "SCRAPPED";
        private String assetNo;
        private String name;
        private String nameEn;
        private Long categoryId;
        private String model;
        private String brand;
        private String serialNo;
        private String supplierName;
        private LocalDate purchaseDate;
        private LocalDate startDate;
        private String invoiceNo;
        private LocalDate warrantyUntil;
        private BigDecimal originalValue;
        private BigDecimal residualRate;
        private Integer lifeMonths;
        private BigDecimal initDepAmount;
        private Integer initDepMonths;
        private String initDepPeriod;
        private BigDecimal accDep;
        private Integer depMonths;
        private String lastDepPeriod;
        private String status;
        private Long useDeptId;
        private String keeper;
        private String location;
        private Integer repairing;
        private Integer scrapPending;
        private LocalDate scrapDate;
        private BigDecimal scrapNetValue;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("eqp_move")
    public static class Move extends BaseEntity {
        public static final String CREATE = "CREATE", IMPORT = "IMPORT", ASSIGN = "ASSIGN", TRANSFER = "TRANSFER", RETURN = "RETURN",
                SCRAP = "SCRAP", EDIT = "EDIT";
        private Long assetId;
        private String moveType;
        private Long fromDeptId;
        private Long toDeptId;
        private String fromKeeper;
        private String toKeeper;
        private LocalDate moveDate;
        private String remark;
        private Long operatorId;
        private String operatorName;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("eqp_repair")
    public static class Repair extends BaseEntity {
        public static final String REPORTED = "REPORTED", REPAIRING = "REPAIRING", DONE = "DONE", CANCELLED = "CANCELLED";
        private String repairNo;
        private Long assetId;
        private Long deptId;
        private String status;
        private Integer urgent;
        private String faultDesc;
        private String contact;
        private Long reporterId;
        private String reporterName;
        private LocalDateTime reportedAt;
        private String accepterName;
        private LocalDateTime acceptedAt;
        private String repairer;
        private String repairMode;
        private String vendorName;
        private BigDecimal cost;
        private String resultDesc;
        private LocalDateTime finishedAt;
        private String finisherName;
        private String cancelReason;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("eqp_scrap")
    public static class Scrap extends BaseEntity {
        public static final String SUBMITTED = "SUBMITTED", APPROVED = "APPROVED", REJECTED = "REJECTED", CANCELLED = "CANCELLED";
        private String scrapNo;
        private Long assetId;
        private Long deptId;
        private String status;
        private String reason;
        private String disposalMode;
        private Long applicantId;
        private String applicantName;
        private LocalDateTime appliedAt;
        private BigDecimal originalValue;
        private BigDecimal accDep;
        private BigDecimal netValue;
        private Long reviewerId;
        private String reviewerName;
        private LocalDateTime reviewedAt;
        private String reviewRemark;
        private String cancelReason;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("eqp_dep")
    public static class Dep extends BaseEntity {
        private String period;
        private Long assetId;
        private Long categoryId;
        private Long deptId;
        private BigDecimal amount;
        private BigDecimal accAfter;
        private BigDecimal netAfter;
        private Integer monthNo;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("eqp_dep_log")
    public static class DepLog extends BaseEntity {
        private String period;
        private String action;
        private Integer assetCount;
        private BigDecimal amount;
        private String operatorName;
    }
}

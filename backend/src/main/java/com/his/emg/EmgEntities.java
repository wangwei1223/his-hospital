package com.his.emg;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 离线应急（EMG）表与 Mapper。快照表只在应急服务器上有数据，整表替换。 */
public final class EmgEntities {
    private EmgEntities() {}

    // ---------------------------------------------------------------- 快照
    @Data @TableName("emg_snap_dept")
    public static class SnapDept { @TableId(type = IdType.INPUT) private Long id; private String code; private String name; private String nameEn; private String unitType; private Long parentId; }

    @Data @TableName("emg_snap_staff")
    public static class SnapStaff { @TableId(type = IdType.INPUT) private Long id; private String code; private String name; private String nameEn; private Long deptId; private String staffType; private String titleCode; }

    @Data @TableName("emg_snap_dict")
    public static class SnapDict { @TableId(type = IdType.INPUT) private Long id; private String typeCode; private String itemCode; private String name; private String nameEn; private Integer sortNo; }

    @Data @TableName("emg_snap_item")
    public static class SnapItem {
        @TableId(type = IdType.ASSIGN_ID) private Long id;
        private String itemType; private String code; private String name; private String nameEn; private String pinyin; private String spec; private String unit;
        private String feeCategory; private String drugCategory; private Integer qtyDecimals; private BigDecimal price;
    }

    @Data @TableName("emg_snap_stock")
    public static class SnapStock { @TableId(type = IdType.ASSIGN_ID) private Long id; private Long pharmacyId; private String drugCode; private BigDecimal qty; }

    @Data @TableName("emg_snap_patient")
    public static class SnapPatient {
        @TableId(type = IdType.INPUT) private Long id;
        private String patientNo; private String name; private String pinyin; private String genderCode; private LocalDate birthDate; private String idNoHash;
        private String phoneHash; private String idNoMasked; private String phoneMasked; private String insuranceNo; private Integer allergy; private Integer temporary;
    }

    @Data @TableName("emg_snap_schedule")
    public static class SnapSchedule {
        @TableId(type = IdType.INPUT) private Long id;
        private Long deptId; private Long doctorId; private LocalDate workDate; private String period; private String startTime; private String endTime;
        private String clinicType; private String chargeItemCode; private BigDecimal fee; private Integer capacity; private Integer used; private String status;
    }

    // ---------------------------------------------------------------- 业务
    @Data @EqualsAndHashCode(callSuper = true) @TableName("emg_sync_log")
    public static class SyncLog extends BaseEntity {
        private String kind; private String serverCode; private Integer ok; private LocalDateTime generatedAt; private String counts; private String message; private String clientIp;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emg_patient")
    public static class Patient extends BaseEntity {
        private String serverCode; private Long srcId; private Long batchId; private Long mainPatientId; private String name; private String genderCode; private LocalDate birthDate;
        private String idNoEnc; private String idNoHash; private String phoneEnc; private String phoneHash; private String resolveAction; private Long resolvedPatientId;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emg_visit")
    public static class Visit extends BaseEntity {
        private String serverCode; private Long srcId; private Long batchId; private String visitNo; private Long patientId; private Long deptId; private Long doctorId;
        private Long scheduleId; private String clinicType; private LocalDateTime visitAt; private Long operatorId; private String operatorName; private String status;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emg_bill")
    public static class Bill extends BaseEntity {
        private String serverCode; private Long srcId; private Long batchId; private String billNo; private Long patientId; private Long visitId; private Long deptId;
        private Long doctorId; private BigDecimal total; private String payMethod; private String payRef; private String status; private LocalDateTime paidAt;
        private Long cashierId; private String cashierName; private LocalDateTime refundedAt; private String refundByName; private String refundReason;
        private String dispenseStatus; private String uploadStatus; private LocalDateTime uploadedAt; private String postStatus; private LocalDateTime postedAt;
        private String postedByName; private String checksum;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emg_bill_item")
    public static class BillItem extends BaseEntity {
        private Long srcId; private Long billId; private String kind; private String itemCode; private String itemName; private String itemNameEn; private String spec;
        private String unit; private String feeCategory; private BigDecimal price; private BigDecimal qty; private BigDecimal amount; private Long pharmacyId;
        private Integer dispensed; private LocalDateTime dispensedAt; private String dispensedByName;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emg_batch")
    public static class Batch extends BaseEntity {
        private String serverCode; private String batchNo; private Integer billCount; private BigDecimal paidAmount; private BigDecimal refundAmount; private Integer issuedCount;
        private String billMin; private String billMax; private String status; private LocalDateTime sentAt; private String uploaderName; private LocalDateTime receivedAt;
        private LocalDateTime postedAt; private String postedByName; private String message;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emg_manifest")
    public static class Manifest extends BaseEntity {
        private Long batchId; private Long cashierId; private String cashierName; private String payMethod; private Integer paidCount; private BigDecimal paidAmount;
        private Integer refundCount; private BigDecimal refundAmount;
    }

    @Mapper public interface SnapDeptMapper extends BaseMapper<SnapDept> { @Delete("DELETE FROM emg_snap_dept") void clear(); }
    @Mapper public interface SnapStaffMapper extends BaseMapper<SnapStaff> { @Delete("DELETE FROM emg_snap_staff") void clear(); }
    @Mapper public interface SnapDictMapper extends BaseMapper<SnapDict> { @Delete("DELETE FROM emg_snap_dict") void clear(); }
    @Mapper public interface SnapItemMapper extends BaseMapper<SnapItem> { @Delete("DELETE FROM emg_snap_item") void clear(); }
    @Mapper public interface SnapStockMapper extends BaseMapper<SnapStock> { @Delete("DELETE FROM emg_snap_stock") void clear(); }
    @Mapper public interface SnapPatientMapper extends BaseMapper<SnapPatient> { @Delete("DELETE FROM emg_snap_patient") void clear(); }
    @Mapper public interface SnapScheduleMapper extends BaseMapper<SnapSchedule> { @Delete("DELETE FROM emg_snap_schedule") void clear(); }
    @Mapper public interface SyncLogMapper extends BaseMapper<SyncLog> {}
    @Mapper public interface PatientMapper extends BaseMapper<Patient> {}
    @Mapper public interface VisitMapper extends BaseMapper<Visit> {}
    @Mapper public interface BillMapper extends BaseMapper<Bill> {}
    @Mapper public interface BillItemMapper extends BaseMapper<BillItem> {}
    @Mapper public interface BatchMapper extends BaseMapper<Batch> {}
    @Mapper public interface ManifestMapper extends BaseMapper<Manifest> {}
}

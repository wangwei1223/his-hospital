package com.his.pharmacy;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 住院药房：领药单、领药明细（对应执行记录）、病区退药单。数量一律按药品最小单位。 */
public final class IpPharmacyEntities {
    private IpPharmacyEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_ip_req")
    public static class IpReq extends BaseEntity {
        public static final String DAILY = "DAILY", TEMP = "TEMP";
        public static final String SUBMITTED = "SUBMITTED", DISPENSED = "DISPENSED", CANCELLED = "CANCELLED";
        private String reqNo;
        private Long wardId;
        private Long pharmacyId;
        private String kind;
        private LocalDate planDate;
        private String status;
        private Integer itemCount;
        private Integer patientCount;
        private BigDecimal amount;
        private Long submittedBy;
        private String submittedName;
        private LocalDateTime submittedAt;
        private Long dispensedBy;
        private String dispensedName;
        private LocalDateTime dispensedAt;
        private String cancelReason;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_ip_req_item")
    public static class IpReqItem extends BaseEntity {
        public static final String PENDING = "PENDING", DISPENSED = "DISPENSED", SHORT = "SHORT", CANCELLED = "CANCELLED";
        private Long reqId;
        private Long admissionId;
        private Long patientId;
        private String drugCode;
        private String drugName;
        private String spec;
        private String unit;
        private BigDecimal needQty;
        private BigDecimal qty;
        private Integer doseCount;
        private String status;
        private BigDecimal returnedQty;
        private Long chargeId;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_ip_req_exec")
    public static class IpReqExec extends BaseEntity {
        public static final String ACTIVE = "ACTIVE", RELEASED = "RELEASED";
        private Long reqId;
        private Long reqItemId;
        private Long execId;
        private Long orderId;
        private BigDecimal needQty;
        private String status;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_ip_return")
    public static class IpReturn extends BaseEntity {
        public static final String SUBMITTED = "SUBMITTED", CONFIRMED = "CONFIRMED", REJECTED = "REJECTED", CANCELLED = "CANCELLED";
        private String returnNo;
        private Long wardId;
        private Long pharmacyId;
        private String status;
        private Integer itemCount;
        private BigDecimal amount;
        private Long submittedBy;
        private String submittedName;
        private LocalDateTime submittedAt;
        private Long confirmedBy;
        private String confirmedName;
        private LocalDateTime confirmedAt;
        private String rejectReason;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("pha_ip_return_item")
    public static class IpReturnItem extends BaseEntity {
        private Long returnId;
        private Long reqItemId;
        private Long admissionId;
        private Long patientId;
        private String drugCode;
        private String drugName;
        private String spec;
        private String unit;
        private BigDecimal qty;
        private String reason;
    }

    @Mapper public interface IpReqMapper extends BaseMapper<IpReq> {
        @Update("UPDATE pha_ip_req SET status = #{to}, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = #{id} AND status = #{from} AND deleted = 0")
        int transit(@Param("id") Long id, @Param("from") String from, @Param("to") String to);
    }
    @Mapper public interface IpReqItemMapper extends BaseMapper<IpReqItem> {
        @Update("UPDATE pha_ip_req_item SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
    @Mapper public interface IpReqExecMapper extends BaseMapper<IpReqExec> {}
    @Mapper public interface IpReturnMapper extends BaseMapper<IpReturn> {
        @Update("UPDATE pha_ip_return SET status = #{to}, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = #{id} AND status = #{from} AND deleted = 0")
        int transit(@Param("id") Long id, @Param("from") String from, @Param("to") String to);
    }
    @Mapper public interface IpReturnItemMapper extends BaseMapper<IpReturnItem> {
        @Update("UPDATE pha_ip_return_item SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
}

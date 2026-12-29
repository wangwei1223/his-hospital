package com.his.hr;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 人事排班（OPS-04）表与 Mapper。 */
public final class HrEntities {
    private HrEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("hr_profile")
    public static class Profile extends BaseEntity {
        private Long staffId;
        private String education;
        private String degree;
        private String school;
        private String major;
        private LocalDate gradDate;
        private String employType;
        private LocalDate workStart;
        private LocalDate contractStart;
        private LocalDate contractEnd;
        private LocalDate titleDate;
        private String nurseLevel;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("hr_cert")
    public static class Cert extends BaseEntity {
        private Long staffId;
        private String certType;
        private String certName;
        private String certNo;
        private String issuer;
        private LocalDate issuedOn;
        private LocalDate expiresOn;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("hr_shift")
    public static class Shift extends BaseEntity {
        private String code;
        private String abbr;
        private String abbrEn;
        private String name;
        private String nameEn;
        private String kind;
        private String startTime;
        private String endTime;
        private BigDecimal hours;
        private String color;
        private Integer minStaff;
        private Integer sortNo;
        private Integer status;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("hr_roster_week")
    public static class RosterWeek extends BaseEntity {
        private Long deptId;
        private LocalDate weekStart;
        private String status;
        private LocalDateTime publishedAt;
        private String publishedName;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("hr_roster_item")
    public static class RosterItem extends BaseEntity {
        private Long deptId;
        private LocalDate weekStart;
        private LocalDate dutyDate;
        private Long staffId;
        private Long shiftId;
    }

    @Mapper public interface ProfileMapper extends BaseMapper<Profile> {}
    @Mapper public interface CertMapper extends BaseMapper<Cert> {}
    @Mapper public interface ShiftMapper extends BaseMapper<Shift> {}
    @Mapper public interface WeekMapper extends BaseMapper<RosterWeek> {}
    @Mapper public interface ItemMapper extends BaseMapper<RosterItem> {}
}

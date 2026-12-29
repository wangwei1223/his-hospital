package com.his.ops;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 绩效（OPS-03）表与 Mapper。 */
public final class PerfEntities {
    private PerfEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("ops_perf_rule")
    public static class Rule extends BaseEntity {
        private String code;
        private String name;
        private String nameEn;
        private String indicator;
        private String target;
        private String deptClass;
        private String deptIds;
        private BigDecimal rate;
        private Integer sortNo;
        private Integer status;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("ops_perf_period")
    public static class PerfPeriod extends BaseEntity {
        private String period;
        private String status;
        private LocalDateTime calcAt;
        private String calcName;
        private LocalDateTime lockedAt;
        private String lockedName;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("ops_perf_line")
    public static class Line extends BaseEntity {
        private String period;
        private Long ruleId;
        private String ruleCode;
        private String ruleName;
        private String ruleNameEn;
        private String indicator;
        private String target;
        private Long deptId;
        private Long staffId;
        private BigDecimal base;
        private BigDecimal rate;
        private BigDecimal amount;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("ops_perf_adjust")
    public static class Adjust extends BaseEntity {
        private String period;
        private String kind;
        private Long deptId;
        private Long staffId;
        private BigDecimal value;
        private String reason;
    }

    @Mapper public interface RuleMapper extends BaseMapper<Rule> {}
    @Mapper public interface PeriodMapper extends BaseMapper<PerfPeriod> {}
    @Mapper public interface LineMapper extends BaseMapper<Line> {}
    @Mapper public interface AdjustMapper extends BaseMapper<Adjust> {}
}

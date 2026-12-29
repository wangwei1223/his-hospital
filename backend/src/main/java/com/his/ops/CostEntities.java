package com.his.ops;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 成本核算（OPS-02）表与 Mapper。 */
public final class CostEntities {
    private CostEntities() {}

    public static final String OPEN = "OPEN", LOCKED = "LOCKED";
    public static final String AUTO = "AUTO", MANUAL = "MANUAL";

    @Data @EqualsAndHashCode(callSuper = true) @TableName("ops_cost_period")
    public static class CostPeriod extends BaseEntity {
        private String period;
        private String status;
        private LocalDateTime calcAt;
        private String calcName;
        private LocalDateTime lockedAt;
        private String lockedName;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("ops_cost_item")
    public static class CostItem extends BaseEntity {
        private String period;
        private Long deptId;
        private String category;
        private String source;
        private BigDecimal amount;
        private String remark;
    }

    @Mapper public interface PeriodMapper extends BaseMapper<CostPeriod> {}
    @Mapper public interface ItemMapper extends BaseMapper<CostItem> {}
}

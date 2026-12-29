package com.his.exam;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.exam.ExamEntities.*;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public final class ExamMappers {
    private ExamMappers() {}

    @Mapper
    public interface OrderMapper extends BaseMapper<ExamOrder> {
        @Update("UPDATE exm_order SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }

    @Mapper
    public interface OrderItemMapper extends BaseMapper<ExamOrderItem> {}

    @Mapper
    public interface ReportMapper extends BaseMapper<ExamReport> {}

    @Mapper
    public interface ResultMapper extends BaseMapper<ExamResult> {}

    @Mapper
    public interface CriticalMapper extends BaseMapper<ExamCritical> {
        @Update("UPDATE exm_critical SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);

        /** 超时未处理：标记已提醒科室主任（只标记一次）。 */
        @Update("UPDATE exm_critical SET escalated_at = CURRENT_TIMESTAMP, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE status = 'PENDING' AND escalated_at IS NULL AND created_at < #{before} AND deleted = 0")
        int escalate(@Param("before") java.time.LocalDateTime before);
    }
}

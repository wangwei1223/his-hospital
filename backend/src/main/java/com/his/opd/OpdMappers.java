package com.his.opd;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public final class OpdMappers {
    private OpdMappers() {}
    @Mapper public interface TemplateMapper extends BaseMapper<ScheduleTemplate> {}
    @Mapper public interface ScheduleMapper extends BaseMapper<Schedule> {}
    @Mapper public interface RoomMapper extends BaseMapper<Room> {}
    @Mapper public interface CallMapper extends BaseMapper<Call> {}

    @Mapper public interface SlotMapper extends BaseMapper<Slot> {
        /** 占号：仅在还有余号时成功（返回 1）。 */
        @Update("UPDATE opd_slot SET used = used + 1, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND used < capacity AND deleted = 0")
        int take(@Param("id") Long id);

        @Update("UPDATE opd_slot SET used = used - 1, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND used > 0 AND deleted = 0")
        int release(@Param("id") Long id);

        /** 分配序号前锁定时段，避免并发取到同一个序号。 */
        @Select("SELECT id FROM opd_slot WHERE id = #{id} FOR UPDATE")
        Long lock(@Param("id") Long id);
    }

    @Mapper public interface VisitMapper extends BaseMapper<Visit> {
        @Select("SELECT queue_no FROM opd_visit WHERE schedule_id = #{scheduleId} AND queue_no IS NOT NULL "
                + "AND status <> 'CANCELLED' AND deleted = 0")
        List<Integer> usedQueueNos(@Param("scheduleId") Long scheduleId);

        @Update("UPDATE opd_visit SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
}

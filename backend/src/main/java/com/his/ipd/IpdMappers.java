package com.his.ipd;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public final class IpdMappers {
    private IpdMappers() {}

    @Mapper public interface BedMapper extends BaseMapper<IpdEntities.Bed> {
        /** 占床：仅空床可占（返回 1 表示成功），避免两个护士同时把同一张床分给不同患者。 */
        @Update("UPDATE ipd_bed SET status = 'OCCUPIED', admission_id = #{admissionId}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND status = 'FREE' AND deleted = 0")
        int occupy(@Param("id") Long id, @Param("admissionId") Long admissionId);

        /** 释放：仅释放该住院记录占用的床。 */
        @Update("UPDATE ipd_bed SET status = 'FREE', admission_id = NULL, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND admission_id = #{admissionId} AND deleted = 0")
        int release(@Param("id") Long id, @Param("admissionId") Long admissionId);
    }

    @Mapper public interface NoticeMapper extends BaseMapper<IpdEntities.AdmitNotice> {
        @Update("UPDATE ipd_admit_notice SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);

        /** 状态抢占：只有状态为 from 的入院证才能改为 to。 */
        @Update("UPDATE ipd_admit_notice SET status = #{to}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND status = #{from} AND deleted = 0")
        int transit(@Param("id") Long id, @Param("from") String from, @Param("to") String to);
    }

    @Mapper public interface AdmissionMapper extends BaseMapper<IpdEntities.Admission> {
        @Update("UPDATE ipd_admission SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);

        @Update("UPDATE ipd_admission SET status = #{to}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND status = #{from} AND deleted = 0")
        int transit(@Param("id") Long id, @Param("from") String from, @Param("to") String to);
    }

    @Mapper public interface BedStayMapper extends BaseMapper<IpdEntities.BedStay> {}

    @Mapper public interface DayChargeMapper extends BaseMapper<IpdEntities.DayCharge> {
        @Update("UPDATE ipd_day_charge SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);

        /** 撤销出院：删除因出院冲销的记录（物理删除，让这些日子能重新计费；冲销的费用明细保留）。 */
        @org.apache.ibatis.annotations.Delete("DELETE FROM ipd_day_charge WHERE admission_id = #{admissionId} AND bill_date >= #{from} "
                + "AND status = 'REVERSED' AND reverse_reason = #{reason}")
        int purgeReversed(@Param("admissionId") Long admissionId, @Param("from") java.time.LocalDate from, @Param("reason") String reason);
    }
}

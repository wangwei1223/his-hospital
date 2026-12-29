package com.his.billing;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public final class BillingMappers {
    private BillingMappers() {}
    @Mapper public interface ChargeMapper extends BaseMapper<Charge> {
        /** 按科室（执行科室，没有则开单科室）汇总某类项目的计费数量与金额：未缴费 + 已缴费（含冲账负数行），不含已退费 / 已作废。 */
        @org.apache.ibatis.annotations.Select("SELECT COALESCE(exec_dept_id, order_dept_id) AS dept, item_code AS code, SUM(qty) AS qty, SUM(amount) AS amount "
                + "FROM bil_charge WHERE deleted = 0 AND item_type = #{t} AND status IN ('UNPAID', 'PAID') AND charge_time >= #{f} AND charge_time < #{to} "
                + "GROUP BY COALESCE(exec_dept_id, order_dept_id), item_code")
        java.util.List<java.util.Map<String, Object>> usageByDept(@Param("t") String itemType, @Param("f") java.time.LocalDateTime from,
                                                               @Param("to") java.time.LocalDateTime to);

        @Update("UPDATE bil_charge SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);

        /** 门诊收费：把未缴费明细挂到结算单上（已被别的结算单占用、或已作废的不改），返回更新行数。 */
        @Update("<script>UPDATE bil_charge SET settlement_id = #{sid}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE settlement_id IS NULL AND status = 'UNPAID' AND deleted = 0 AND id IN "
                + "<foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach></script>")
        int attach(@Param("sid") Long sid, @Param("ids") java.util.Collection<Long> ids);
    }
    @Mapper public interface PaymentMapper extends BaseMapper<Payment> {}
    @Mapper public interface IpUndoMapper extends BaseMapper<BillingEntities.IpUndo> {
        @Update("UPDATE bil_ip_undo SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
        @Update("UPDATE bil_ip_undo SET status = #{to}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND status = #{from} AND deleted = 0")
        int transit(@Param("id") Long id, @Param("from") String from, @Param("to") String to);
    }
    @Mapper public interface InvoiceMapper extends BaseMapper<BillingEntities.Invoice> {
        @Update("UPDATE bil_invoice SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
    @Mapper public interface RefundRequestMapper extends BaseMapper<BillingEntities.RefundRequest> {
        @Update("UPDATE bil_refund_request SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
        /** 状态抢占：只有状态为 from 的申请才能改为 to。 */
        @Update("UPDATE bil_refund_request SET status = #{to}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND status = #{from} AND deleted = 0")
        int transit(@Param("id") Long id, @Param("from") String from, @Param("to") String to);
    }
    @Mapper public interface RefundRequestItemMapper extends BaseMapper<BillingEntities.RefundRequestItem> {}
    @Mapper public interface DailyCloseMapper extends BaseMapper<BillingEntities.DailyClose> {}

    @Mapper public interface SettlementMapper extends BaseMapper<Settlement> {
        /** 抢占结算：只有状态为 from 的单据才能改为 to，返回 1 表示抢到。 */
        @Update("UPDATE bil_settlement SET status = #{to}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND status = #{from} AND deleted = 0")
        int transit(@Param("id") Long id, @Param("from") String from, @Param("to") String to);

        /** 日结：把本次包含的单据标上日结单号（已被别的日结占用的不改）。 */
        @Update("<script>UPDATE bil_settlement SET daily_close_id = #{closeId}, updated_at = CURRENT_TIMESTAMP "
                + "WHERE daily_close_id IS NULL AND deleted = 0 AND id IN <foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach></script>")
        int markClosed(@Param("closeId") Long closeId, @Param("ids") java.util.Collection<Long> ids);

        @Update("UPDATE bil_settlement SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
}

package com.his.pharmacy;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;

public final class PharmacyMappers {
    private PharmacyMappers() {}

    @Mapper public interface StockMapper extends BaseMapper<PharmacyEntities.Stock> {
        /** 锁定库存行（按药品编码排序加锁，避免并发签发死锁）。 */
        @Select("<script>SELECT * FROM pha_stock WHERE pharmacy_id = #{p} AND deleted = 0 AND drug_code IN "
                + "<foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach> ORDER BY drug_code FOR UPDATE</script>")
        List<PharmacyEntities.Stock> lock(@Param("p") Long pharmacyId, @Param("codes") Collection<String> codes);

        /** 库存增减（delta 可正可负）；减少时库存不足返回 0。 */
        @Update("UPDATE pha_stock SET qty = qty + #{d}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND deleted = 0 AND qty + #{d} >= 0")
        int change(@Param("id") Long id, @Param("d") BigDecimal delta);
    }

    @Mapper public interface StockLogMapper extends BaseMapper<PharmacyEntities.StockLog> {
        /** 某发药明细在各批次的净变动（发药为负、退药为正），后发出的批次在前。 */
        @Select("SELECT lot_id AS lot, SUM(qty_change) AS net, MAX(CASE WHEN change_type = #{dt} THEN id END) AS last FROM pha_stock_log "
                + "WHERE item_id = #{item} AND pharmacy_id = #{p} AND drug_code = #{c} AND change_type IN (#{dt}, #{rt}) AND lot_id IS NOT NULL AND deleted = 0 "
                + "GROUP BY lot_id ORDER BY MAX(CASE WHEN change_type = #{dt} THEN id END) DESC NULLS LAST")
        List<Map<String, Object>> outstanding(@Param("item") Long itemId, @Param("p") Long pharmacyId, @Param("c") String drugCode,
                                              @Param("dt") String dispenseType, @Param("rt") String returnType);
        /** 发药明细的批次用量：发出（正数）与退回（正数）。 */
        @Select("<script>SELECT l.item_id AS item, l.lot_id AS lot, MAX(l.batch_no) AS batch, "
                + "SUM(CASE WHEN l.qty_change &lt; 0 THEN -l.qty_change ELSE 0 END) AS dispensed, "
                + "SUM(CASE WHEN l.qty_change &gt; 0 THEN l.qty_change ELSE 0 END) AS returned, MIN(l.id) AS first "
                + "FROM pha_stock_log l WHERE l.deleted = 0 AND l.lot_id IS NOT NULL AND l.change_type IN ('DISPENSE', 'RETURN', 'IP_DISPENSE', 'IP_RETURN') "
                + "AND l.item_id IN <foreach collection='items' item='i' open='(' separator=',' close=')'>#{i}</foreach> "
                + "GROUP BY l.item_id, l.lot_id ORDER BY MIN(l.id)</script>")
        List<Map<String, Object>> uses(@Param("items") Collection<Long> itemIds);
    }
    @Mapper public interface StockLotMapper extends BaseMapper<PharmacyEntities.StockLot> {
        /** 批次数量增减；减少后不足 0 返回 0。 */
        @Update("UPDATE pha_stock_lot SET qty = qty + #{d}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND deleted = 0 AND qty + #{d} >= 0")
        int change(@Param("id") Long id, @Param("d") BigDecimal delta);
        @Select("SELECT COALESCE(SUM(qty), 0) FROM pha_stock_lot WHERE pharmacy_id = #{p} AND drug_code = #{c} AND deleted = 0")
        BigDecimal total(@Param("p") Long pharmacyId, @Param("c") String drugCode);
        /** 已过期批次的数量（按药品）；codes 为空时取全部。 */
        @Select("<script>SELECT drug_code AS code, SUM(qty) AS qty FROM pha_stock_lot WHERE pharmacy_id = #{p} AND deleted = 0 AND qty &gt; 0 "
                + "AND expiry_date IS NOT NULL AND expiry_date &lt;= CURRENT_DATE "
                + "<if test='codes != null'>AND drug_code IN <foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach></if> "
                + "GROUP BY drug_code</script>")
        List<Map<String, Object>> expired(@Param("p") Long pharmacyId, @Param("codes") Collection<String> codes);
    }
    /** 库存对账：只返回不一致的行。 */
    @Mapper public interface ReconcileMapper {
        /** 进销存：期初（from 之前的流水合计，金额按批次进价）。 */
        @Select("SELECT g.drug_code AS code, SUM(g.qty_change) AS qty, SUM(g.qty_change * COALESCE(l.cost_price, 0)) AS cost FROM pha_stock_log g "
                + "LEFT JOIN pha_stock_lot l ON l.id = g.lot_id WHERE g.pharmacy_id = #{p} AND g.deleted = 0 AND g.created_at < #{from} GROUP BY g.drug_code")
        List<Map<String, Object>> ledgerOpen(@Param("p") Long pharmacyId, @Param("from") java.time.LocalDateTime from);

        /** 进销存：本期按流水类型合计。 */
        @Select("SELECT g.drug_code AS code, g.change_type AS type, SUM(g.qty_change) AS qty, SUM(g.qty_change * COALESCE(l.cost_price, 0)) AS cost FROM pha_stock_log g "
                + "LEFT JOIN pha_stock_lot l ON l.id = g.lot_id WHERE g.pharmacy_id = #{p} AND g.deleted = 0 AND g.created_at >= #{from} AND g.created_at < #{to} "
                + "GROUP BY g.drug_code, g.change_type")
        List<Map<String, Object>> ledgerPeriod(@Param("p") Long pharmacyId, @Param("from") java.time.LocalDateTime from, @Param("to") java.time.LocalDateTime to);

        /** 总数 ≠ 批次合计 */
        @Select("SELECT s.drug_code AS code, NULL AS lot, NULL AS batch, s.qty AS expected, COALESCE(SUM(l.qty), 0) AS actual FROM pha_stock s "
                + "LEFT JOIN pha_stock_lot l ON l.pharmacy_id = s.pharmacy_id AND l.drug_code = s.drug_code AND l.deleted = 0 "
                + "WHERE s.pharmacy_id = #{p} AND s.deleted = 0 GROUP BY s.drug_code, s.qty HAVING s.qty <> COALESCE(SUM(l.qty), 0)")
        List<Map<String, Object>> totalVsLots(@Param("p") Long pharmacyId);
        /** 总数 ≠ 流水合计 */
        @Select("SELECT s.drug_code AS code, NULL AS lot, NULL AS batch, s.qty AS expected, COALESCE(x.q, 0) AS actual FROM pha_stock s "
                + "LEFT JOIN (SELECT drug_code, SUM(qty_change) AS q FROM pha_stock_log WHERE pharmacy_id = #{p} AND deleted = 0 GROUP BY drug_code) x "
                + "ON x.drug_code = s.drug_code WHERE s.pharmacy_id = #{p} AND s.deleted = 0 AND s.qty <> COALESCE(x.q, 0)")
        List<Map<String, Object>> totalVsLedger(@Param("p") Long pharmacyId);
        /** 批次数量 ≠ 该批次流水合计 */
        @Select("SELECT t.drug_code AS code, t.id AS lot, t.batch_no AS batch, t.qty AS expected, COALESCE(x.q, 0) AS actual FROM pha_stock_lot t "
                + "LEFT JOIN (SELECT lot_id, SUM(qty_change) AS q FROM pha_stock_log WHERE pharmacy_id = #{p} AND deleted = 0 AND lot_id IS NOT NULL GROUP BY lot_id) x "
                + "ON x.lot_id = t.id WHERE t.pharmacy_id = #{p} AND t.deleted = 0 AND t.qty <> COALESCE(x.q, 0)")
        List<Map<String, Object>> lotVsLedger(@Param("p") Long pharmacyId);
        /** 有库存的过期批次 */
        @Select("SELECT drug_code AS code, id AS lot, batch_no AS batch, qty AS expected, qty AS actual, expiry_date AS expiry FROM pha_stock_lot "
                + "WHERE pharmacy_id = #{p} AND deleted = 0 AND qty > 0 AND expiry_date IS NOT NULL AND expiry_date <= CURRENT_DATE ORDER BY expiry_date")
        List<Map<String, Object>> expiredLots(@Param("p") Long pharmacyId);
        @Select("SELECT COUNT(*) AS drugs, (SELECT COUNT(*) FROM pha_stock_lot WHERE pharmacy_id = #{p} AND deleted = 0 AND qty > 0) AS lots, "
                + "(SELECT COALESCE(SUM(qty * cost_price), 0) FROM pha_stock_lot WHERE pharmacy_id = #{p} AND deleted = 0 AND qty > 0) AS cost, "
                + "(SELECT COUNT(*) FROM pha_stock_lot WHERE pharmacy_id = #{p} AND deleted = 0 AND qty > 0 AND source = 'INIT') AS init_lots "
                + "FROM pha_stock WHERE pharmacy_id = #{p} AND deleted = 0 AND qty > 0")
        Map<String, Object> summary(@Param("p") Long pharmacyId);
        /** 某药库批次（药品 + 批号 + 进价）在各药房的分布与去向。 */
        @Select("SELECT t.id AS lot, t.pharmacy_id AS pharmacy, t.qty AS qty, "
                + "COALESCE(SUM(CASE WHEN l.change_type = 'STORE_IN' THEN l.qty_change END), 0) AS received, "
                + "COALESCE(-SUM(CASE WHEN l.change_type IN ('STORE_RET', 'RET_BACK') THEN l.qty_change END), 0) AS back, "
                + "COALESCE(-SUM(CASE WHEN l.change_type IN ('DISPENSE', 'IP_DISPENSE') THEN l.qty_change END), 0) AS dispensed, "
                + "COALESCE(SUM(CASE WHEN l.change_type IN ('RETURN', 'IP_RETURN') THEN l.qty_change END), 0) AS returned, "
                + "COUNT(DISTINCT CASE WHEN l.change_type IN ('DISPENSE', 'IP_DISPENSE') THEN l.item_id END) AS times "
                + "FROM pha_stock_lot t LEFT JOIN pha_stock_log l ON l.lot_id = t.id AND l.deleted = 0 "
                + "WHERE t.drug_code = #{c} AND t.batch_no = #{b} AND t.cost_price = #{cost} AND t.deleted = 0 GROUP BY t.id, t.pharmacy_id, t.qty ORDER BY t.pharmacy_id")
        List<Map<String, Object>> spread(@Param("c") String drugCode, @Param("b") String batchNo, @Param("cost") BigDecimal costPrice);
    }

    @Mapper public interface StockDocMapper extends BaseMapper<PharmacyEntities.StockDoc> {}
    @Mapper public interface StockDocItemMapper extends BaseMapper<PharmacyEntities.StockDocItem> {}

    @Mapper public interface RxTaskMapper extends BaseMapper<PharmacyEntities.RxTask> {
        @Update("UPDATE pha_rx_task SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }

    @Mapper public interface RxTaskItemMapper extends BaseMapper<PharmacyEntities.RxTaskItem> {
        /** 各药品已预占（已签发未发药）数量。 */
        @Select("<script>SELECT drug_code AS code, SUM(qty) AS qty FROM pha_rx_task_item WHERE pharmacy_id = #{p} AND status = 'RESERVED' "
                + "AND deleted = 0 <if test='codes != null'>AND drug_code IN "
                + "<foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach></if> GROUP BY drug_code</script>")
        List<Map<String, Object>> reserved(@Param("p") Long pharmacyId, @Param("codes") Collection<String> codes);

        /** 状态抢占：只有状态为 from 的明细才改为 to。 */
        @Update("UPDATE pha_rx_task_item SET status = #{to}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND status = #{from} AND deleted = 0")
        int transit(@Param("id") Long id, @Param("from") String from, @Param("to") String to);
    }

    @Mapper public interface DrugReturnMapper extends BaseMapper<PharmacyEntities.DrugReturn> {
        @Update("UPDATE pha_return SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
}

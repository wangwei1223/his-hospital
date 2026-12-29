package com.his.store;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;

public final class StoreMappers {
    private StoreMappers() {}

    @Mapper public interface SupplierMapper extends BaseMapper<StoreEntities.Supplier> {}

    @Mapper public interface StockMapper extends BaseMapper<StoreEntities.Stock> {
        /** 批次数量增减（delta 可正可负）；减少后不足 0 返回 0。 */
        @Update("UPDATE sto_stock SET qty = qty + #{d}, version = version + 1, updated_at = CURRENT_TIMESTAMP "
                + "WHERE id = #{id} AND deleted = 0 AND qty + #{d} >= 0")
        int change(@Param("id") Long id, @Param("d") BigDecimal delta);

        /** 按品种汇总：数量、进价金额、批次数、最近效期。 */
        @Select("<script>SELECT item_code AS code, SUM(qty) AS qty, SUM(qty * cost_price) AS cost, COUNT(*) AS lots, MIN(expiry_date) AS expiry "
                + "FROM sto_stock WHERE store_id = #{s} AND item_kind = #{k} AND deleted = 0 AND qty &gt; 0 GROUP BY item_code</script>")
        List<Map<String, Object>> summary(@Param("s") Long storeId, @Param("k") String kind);
    }

    @Mapper public interface DocMapper extends BaseMapper<StoreEntities.Doc> {}
    @Mapper public interface DocItemMapper extends BaseMapper<StoreEntities.DocItem> {}
    @Mapper public interface StockLogMapper extends BaseMapper<StoreEntities.StockLog> {}

    /** 库房对账：只返回不一致的行。 */
    @Mapper public interface ReconcileMapper {
        /** 批次数量 ≠ 该批次流水合计 */
        @Select("SELECT t.id AS lot, t.item_code AS code, t.batch_no AS batch, t.expiry_date AS expiry, t.qty AS expected, COALESCE(x.q, 0) AS actual FROM sto_stock t "
                + "LEFT JOIN (SELECT stock_id, SUM(qty_change) AS q FROM sto_stock_log WHERE store_id = #{s} AND item_kind = #{k} AND deleted = 0 GROUP BY stock_id) x "
                + "ON x.stock_id = t.id WHERE t.store_id = #{s} AND t.item_kind = #{k} AND t.deleted = 0 AND t.qty <> COALESCE(x.q, 0)")
        java.util.List<java.util.Map<String, Object>> lotVsLedger(@Param("s") Long storeId, @Param("k") String kind);
        /** 有库存的过期批次 */
        @Select("SELECT id AS lot, item_code AS code, batch_no AS batch, expiry_date AS expiry, qty AS expected, qty AS actual FROM sto_stock "
                + "WHERE store_id = #{s} AND item_kind = #{k} AND deleted = 0 AND qty > 0 AND expiry_date IS NOT NULL AND expiry_date <= CURRENT_DATE ORDER BY expiry_date")
        java.util.List<java.util.Map<String, Object>> expiredLots(@Param("s") Long storeId, @Param("k") String kind);
        @Select("SELECT COUNT(DISTINCT item_code) AS items, COUNT(*) AS lots, COALESCE(SUM(qty * cost_price), 0) AS cost FROM sto_stock "
                + "WHERE store_id = #{s} AND item_kind = #{k} AND deleted = 0 AND qty > 0")
        java.util.Map<String, Object> summary(@Param("s") Long storeId, @Param("k") String kind);
    }
    @Mapper public interface ReqMapper extends BaseMapper<StoreEntities.Req> {}
    @Mapper public interface ReqItemMapper extends BaseMapper<StoreEntities.ReqItem> {
        /** 已出库数量增减（拒收时为负）。 */
        @Update("UPDATE sto_req_item SET issued_qty = issued_qty + #{d}, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = #{id} AND deleted = 0")
        int issue(@Param("id") Long id, @Param("d") BigDecimal delta);
    }

    @Mapper public interface DeptReqMapper extends BaseMapper<StoreEntities.DeptReq> {}
    @Mapper public interface DeptReqItemMapper extends BaseMapper<StoreEntities.DeptReqItem> {
        @Update("UPDATE sto_dreq_item SET issued_qty = issued_qty + #{d}, version = version + 1, updated_at = CURRENT_TIMESTAMP WHERE id = #{id} AND deleted = 0")
        int issue(@Param("id") Long id, @Param("d") BigDecimal delta);
    }
    @Mapper public interface CheckMapper extends BaseMapper<StoreEntities.Check> {}
    @Mapper public interface CheckItemMapper extends BaseMapper<StoreEntities.CheckItem> {}
    @Mapper public interface ItemLimitMapper extends BaseMapper<StoreEntities.ItemLimit> {}
    @Mapper public interface PlanMapper extends BaseMapper<StoreEntities.Plan> {}
    @Mapper public interface PlanItemMapper extends BaseMapper<StoreEntities.PlanItem> {}
    @Mapper public interface PriceAdjMapper extends BaseMapper<StoreEntities.PriceAdj> {}
    @Mapper public interface PriceAdjItemMapper extends BaseMapper<StoreEntities.PriceAdjItem> {}

    /** 采购建议、预警、进销存、调价用的统计查询（只读本模块的表）。 */
    @Mapper public interface StatMapper {
        /** 各品种可用库存（未过期、数量 &gt; 0）。 */
        @Select("SELECT item_code AS code, SUM(qty) AS qty FROM sto_stock WHERE store_id = #{s} AND item_kind = #{k} AND deleted = 0 AND qty > 0 "
                + "AND (expiry_date IS NULL OR expiry_date > CURRENT_DATE) GROUP BY item_code")
        List<Map<String, Object>> usable(@Param("s") Long storeId, @Param("k") String kind);

        /** 未审核的入库单（草稿、待审核）各品种数量。 */
        @Select("SELECT i.item_code AS code, SUM(i.base_qty) AS qty FROM sto_doc_item i JOIN sto_doc d ON d.id = i.doc_id "
                + "WHERE d.store_id = #{s} AND d.item_kind = #{k} AND d.doc_type = 'IN' AND d.status IN ('DRAFT','SUBMITTED') AND d.deleted = 0 AND i.deleted = 0 "
                + "GROUP BY i.item_code")
        List<Map<String, Object>> pendingIn(@Param("s") Long storeId, @Param("k") String kind);

        /** 待审核、已审核（采购中）计划各品种计划数量。 */
        @Select("SELECT i.plan_id AS plan, i.item_code AS code, SUM(i.base_qty) AS qty FROM sto_plan_item i JOIN sto_plan p ON p.id = i.plan_id "
                + "WHERE p.store_id = #{s} AND p.item_kind = #{k} AND p.status IN ('SUBMITTED','REVIEWED') AND p.deleted = 0 AND i.deleted = 0 GROUP BY i.plan_id, i.item_code")
        List<Map<String, Object>> openPlans(@Param("s") Long storeId, @Param("k") String kind);

        /** 引用计划的入库单各品种数量：status 为单据状态集合。 */
        @Select("<script>SELECT d.plan_id AS plan, i.item_code AS code, SUM(i.base_qty) AS qty FROM sto_doc_item i JOIN sto_doc d ON d.id = i.doc_id "
                + "WHERE d.plan_id IN <foreach collection='plans' item='x' open='(' separator=',' close=')'>#{x}</foreach> AND d.doc_type = 'IN' "
                + "AND d.status IN <foreach collection='st' item='x' open='(' separator=',' close=')'>#{x}</foreach> AND d.deleted = 0 AND i.deleted = 0 "
                + "GROUP BY d.plan_id, i.item_code</script>")
        List<Map<String, Object>> planIn(@Param("plans") Collection<Long> planIds, @Param("st") Collection<String> statuses);

        /** 药房未发完的请领（待处理、部分出库）各药品待发数量。 */
        @Select("SELECT code, SUM(qty) AS qty FROM ("
                + "SELECT i.drug_code AS code, i.base_qty - i.issued_qty AS qty FROM sto_req_item i JOIN sto_req r ON r.id = i.req_id "
                + "WHERE r.store_id = #{s} AND r.status IN ('SUBMITTED','PARTIAL') AND r.deleted = 0 AND i.deleted = 0 AND i.base_qty > i.issued_qty "
                + "UNION ALL SELECT i.item_code AS code, i.base_qty - i.issued_qty AS qty FROM sto_dreq_item i JOIN sto_dreq r ON r.id = i.req_id "
                + "WHERE r.store_id = #{s} AND r.status IN ('SUBMITTED','PARTIAL') AND r.deleted = 0 AND i.deleted = 0 AND i.base_qty > i.issued_qty"
                + ") t GROUP BY code")
        List<Map<String, Object>> demand(@Param("s") Long storeId);

        /** 各品种最近一次审核入库的供应商与最小单位进价。 */
        @Select("<script>SELECT code, supplier, supplier_name, cost FROM (SELECT i.item_code AS code, d.supplier_id AS supplier, d.supplier_name, i.base_cost AS cost, "
                + "ROW_NUMBER() OVER (PARTITION BY i.item_code ORDER BY d.reviewed_at DESC, i.id DESC) AS rn FROM sto_doc_item i JOIN sto_doc d ON d.id = i.doc_id "
                + "WHERE d.store_id = #{s} AND d.item_kind = #{k} AND d.doc_type = 'IN' AND d.status = 'REVIEWED' AND d.deleted = 0 AND i.deleted = 0 "
                + "AND i.item_code IN <foreach collection='codes' item='x' open='(' separator=',' close=')'>#{x}</foreach>) t WHERE rn = 1</script>")
        List<Map<String, Object>> lastIn(@Param("s") Long storeId, @Param("k") String kind, @Param("codes") Collection<String> codes);

        /** 某品种在各库房的结存（调价损益）。 */
        @Select("SELECT store_id AS dept, SUM(qty) AS qty FROM sto_stock WHERE item_kind = #{k} AND item_code = #{c} AND deleted = 0 AND qty > 0 GROUP BY store_id")
        List<Map<String, Object>> qtyByStore(@Param("k") String kind, @Param("c") String code);

        /** 进销存：期初（from 之前的流水合计，金额按批次进价）。 */
        @Select("SELECT item_code AS code, SUM(qty_change) AS qty, SUM(qty_change * cost_price) AS cost FROM sto_stock_log "
                + "WHERE store_id = #{s} AND item_kind = #{k} AND deleted = 0 AND created_at < #{from} GROUP BY item_code")
        List<Map<String, Object>> ledgerOpen(@Param("s") Long storeId, @Param("k") String kind, @Param("from") java.time.LocalDateTime from);

        /** 进销存：本期按流水类型合计。 */
        @Select("SELECT item_code AS code, change_type AS type, SUM(qty_change) AS qty, SUM(qty_change * cost_price) AS cost FROM sto_stock_log "
                + "WHERE store_id = #{s} AND item_kind = #{k} AND deleted = 0 AND created_at >= #{from} AND created_at < #{to} GROUP BY item_code, change_type")
        List<Map<String, Object>> ledgerPeriod(@Param("s") Long storeId, @Param("k") String kind, @Param("from") java.time.LocalDateTime from,
                                               @Param("to") java.time.LocalDateTime to);
    }
}

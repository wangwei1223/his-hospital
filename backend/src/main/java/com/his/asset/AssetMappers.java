package com.his.asset;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

public final class AssetMappers {
    private AssetMappers() {}

    @Mapper public interface CategoryMapper extends BaseMapper<AssetEntities.Category> {}
    @Mapper public interface AssetMapper extends BaseMapper<AssetEntities.Asset> {
        record Totals(Long count, BigDecimal original, BigDecimal acc) {}
        @Select("<script>SELECT COUNT(*) AS count, COALESCE(SUM(original_value), 0) AS original, COALESCE(SUM(acc_dep), 0) AS acc FROM eqp_asset "
                + "WHERE deleted = 0 <if test='ids != null'>AND id IN <foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach></if>"
                + "</script>")
        Totals totalsOf(@Param("ids") List<Long> ids);
    }
    @Mapper public interface MoveMapper extends BaseMapper<AssetEntities.Move> {}
    @Mapper public interface RepairMapper extends BaseMapper<AssetEntities.Repair> {}
    @Mapper public interface ScrapMapper extends BaseMapper<AssetEntities.Scrap> {}
    @Mapper public interface DepMapper extends BaseMapper<AssetEntities.Dep> {
        /** 撤销本期：折旧明细是派生数据，物理删除（唯一索引 asset_id + period）。 */
        @Delete("DELETE FROM eqp_dep WHERE id = #{id}")
        int purge(@Param("id") Long id);

        /** 可撤销的最近期间：不计已报废设备（其折旧随报废定案，不能撤销）。 */
        @Select("SELECT MAX(d.period) FROM eqp_dep d JOIN eqp_asset a ON a.id = d.asset_id AND a.deleted = 0 "
                + "WHERE d.deleted = 0 AND a.status <> 'SCRAPPED'")
        String latestPeriod();

        @Select("SELECT MAX(period) FROM eqp_dep WHERE deleted = 0 AND asset_id = #{assetId} AND period < #{period}")
        String previousOf(@Param("assetId") Long assetId, @Param("period") String period);

        record Sum(Long deptId, Long categoryId, Long count, BigDecimal amount) {}
        @Select("SELECT dept_id AS deptId, category_id AS categoryId, COUNT(*) AS count, SUM(amount) AS amount FROM eqp_dep "
                + "WHERE deleted = 0 AND period = #{period} GROUP BY dept_id, category_id")
        List<Sum> sumByPeriod(@Param("period") String period);

        record PeriodSum(String period, Long count, BigDecimal amount) {}
        @Select("SELECT period, COUNT(*) AS count, SUM(amount) AS amount FROM eqp_dep WHERE deleted = 0 GROUP BY period ORDER BY period DESC LIMIT 24")
        List<PeriodSum> periods();
    }
    @Mapper public interface DepLogMapper extends BaseMapper<AssetEntities.DepLog> {}
}

package com.his.pharmacy;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 供成本核算（1F OPS-02）：期间内各科室药品成本（按批次进价）。
 * 门诊发药 / 退药计入处方开单科室；住院发药 / 退药计入申领病区；盘点损益计入药房。
 */
@Service
public class PharmacyCostService {
    public record DeptCost(Long deptId, BigDecimal amount) {}

    @Mapper
    public interface CostMapper {
        class Raw { public Long deptId; public BigDecimal amount; }

        String COST = "-g.qty_change * COALESCE(l.cost_price, 0)";
        String BASE = " FROM pha_stock_log g LEFT JOIN pha_stock_lot l ON l.id = g.lot_id ";
        String TIME = " g.deleted = 0 AND g.created_at >= #{f} AND g.created_at < #{t} ";

        @Select("SELECT x.dept_id AS dept_id, SUM(x.cost) AS amount FROM ("
                + "SELECT k.dept_id AS dept_id, " + COST + " AS cost" + BASE + "JOIN pha_rx_task k ON k.id = g.ref_id WHERE g.change_type = 'DISPENSE' AND" + TIME
                + "UNION ALL SELECT k.dept_id, " + COST + BASE + "JOIN pha_return r ON r.id = g.ref_id JOIN pha_rx_task k ON k.id = r.task_id "
                + "WHERE g.change_type = 'RETURN' AND" + TIME
                + "UNION ALL SELECT q.ward_id, " + COST + BASE + "JOIN pha_ip_req q ON q.id = g.ref_id WHERE g.change_type = 'IP_DISPENSE' AND" + TIME
                + "UNION ALL SELECT q.ward_id, " + COST + BASE + "JOIN pha_ip_return q ON q.id = g.ref_id WHERE g.change_type = 'IP_RETURN' AND" + TIME
                + "UNION ALL SELECT g.pharmacy_id, " + COST + BASE + "WHERE g.change_type = 'CHECK' AND" + TIME
                + ") x WHERE x.dept_id IS NOT NULL GROUP BY x.dept_id")
        List<Raw> byDept(@Param("f") LocalDateTime from, @Param("t") LocalDateTime to);
    }

    private final CostMapper mapper;

    public PharmacyCostService(CostMapper mapper) { this.mapper = mapper; }

    /** [from, to) 内各科室药品成本。 */
    public List<DeptCost> drugCostByDept(LocalDateTime from, LocalDateTime to) {
        return mapper.byDept(from, to).stream().map(r -> new DeptCost(r.deptId, r.amount == null ? BigDecimal.ZERO : r.amount)).toList();
    }
}

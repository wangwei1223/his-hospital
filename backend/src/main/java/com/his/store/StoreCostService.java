package com.his.store;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 供成本核算（1F OPS-02）：期间内各科室物资成本（全院，不受数据范围限制）。
 * 科室领用出库按审核时间计入领用科室（被拒收的不计），科室退库按接收时间冲减；库房报损按审核时间计入库房本身。
 * kind = MATERIAL / DRUG（药库报损计入药品费）。
 */
@Service
public class StoreCostService {
    public record DeptCost(Long deptId, String kind, BigDecimal amount) {}

    @Mapper
    public interface CostMapper {
        class Raw { public Long deptId; public String kind; public BigDecimal amount; }

        @Select("SELECT x.dept_id AS dept_id, x.kind AS kind, SUM(x.cost) AS amount FROM ("
                + "SELECT d.target_dept_id AS dept_id, d.item_kind AS kind, i.cost_amount AS cost FROM sto_doc d JOIN sto_doc_item i ON i.doc_id = d.id "
                + "WHERE d.deleted = 0 AND i.deleted = 0 AND d.doc_type = 'DOUT' AND d.status IN ('REVIEWED', 'RECEIVED') AND d.reviewed_at >= #{f} AND d.reviewed_at < #{t} "
                + "UNION ALL SELECT d.target_dept_id, d.item_kind, -i.cost_amount FROM sto_doc d JOIN sto_doc_item i ON i.doc_id = d.id "
                + "WHERE d.deleted = 0 AND i.deleted = 0 AND d.doc_type = 'DRET' AND d.status = 'RECEIVED' AND d.received_at >= #{f} AND d.received_at < #{t} "
                + "UNION ALL SELECT d.store_id, d.item_kind, i.cost_amount FROM sto_doc d JOIN sto_doc_item i ON i.doc_id = d.id "
                + "WHERE d.deleted = 0 AND i.deleted = 0 AND d.doc_type = 'LOSS' AND d.status = 'REVIEWED' AND d.reviewed_at >= #{f} AND d.reviewed_at < #{t} "
                + ") x WHERE x.dept_id IS NOT NULL GROUP BY x.dept_id, x.kind")
        List<Raw> byDept(@Param("f") LocalDateTime from, @Param("t") LocalDateTime to);
    }

    private final CostMapper mapper;

    public StoreCostService(CostMapper mapper) { this.mapper = mapper; }

    /** [from, to) 内各科室物资成本。 */
    public List<DeptCost> costByDept(LocalDateTime from, LocalDateTime to) {
        return mapper.byDept(from, to).stream().map(r -> new DeptCost(r.deptId, r.kind, r.amount == null ? BigDecimal.ZERO : r.amount)).toList();
    }
}

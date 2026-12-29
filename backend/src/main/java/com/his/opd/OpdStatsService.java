package com.his.opd;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/**
 * 门诊工作量统计口径（供运营管理 OPS-05 经营报表使用）：按就诊日期。
 * 门诊人次 = 已挂号且未退号；退号 = 已挂号后取消；预约 = 通过预约挂号；接诊 = 医生已接诊；爽约 = 预约未挂号。
 */
@Service
public class OpdStatsService {
    /** 一行：按日期、科室、医生、号别、是否预约汇总的各类人次。 */
    public record VisitRow(LocalDate day, Long deptId, Long doctorId, String clinicType, boolean booked, int visits, int seen, int cancelled,
                           int noShow) {}

    public static class Raw {
        public LocalDate day; public Long deptId; public Long doctorId; public String clinicType; public Integer booked;
        public Integer visits; public Integer seen; public Integer cancelled; public Integer noShow;
    }

    @Mapper
    public interface StatsMapper {
        @Select("SELECT v.visit_date AS day, v.dept_id AS dept_id, v.doctor_id AS doctor_id, v.clinic_type AS clinic_type, v.booked AS booked, "
                + "SUM(CASE WHEN v.registered_at IS NOT NULL AND v.status <> 'CANCELLED' THEN 1 ELSE 0 END) AS visits, "
                + "SUM(CASE WHEN v.registered_at IS NOT NULL AND v.status <> 'CANCELLED' AND v.seen_at IS NOT NULL THEN 1 ELSE 0 END) AS seen, "
                + "SUM(CASE WHEN v.registered_at IS NOT NULL AND v.status = 'CANCELLED' THEN 1 ELSE 0 END) AS cancelled, "
                + "SUM(CASE WHEN v.status = 'NO_SHOW' THEN 1 ELSE 0 END) AS no_show "
                + "FROM opd_visit v WHERE v.deleted = 0 AND v.visit_date >= #{f} AND v.visit_date <= #{t} "
                + "GROUP BY v.visit_date, v.dept_id, v.doctor_id, v.clinic_type, v.booked")
        List<Raw> visits(@Param("f") LocalDate from, @Param("t") LocalDate to);
    }

    private final StatsMapper stats;

    public OpdStatsService(StatsMapper stats) { this.stats = stats; }

    public List<VisitRow> visits(LocalDate from, LocalDate to) {
        return stats.visits(from, to).stream().map(r -> new VisitRow(r.day, r.deptId, r.doctorId, r.clinicType, r.booked != null && r.booked == 1,
                n(r.visits), n(r.seen), n(r.cancelled), n(r.noShow))).toList();
    }

    private static int n(Integer i) { return i == null ? 0 : i; }
}

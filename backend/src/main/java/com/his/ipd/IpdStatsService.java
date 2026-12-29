package com.his.ipd;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 住院工作量统计口径（供运营管理 OPS-05 经营报表使用）。
 * <ul>
 *   <li>入院：入院登记时间在期间内（不含已取消）；出院：出院时间在期间内。</li>
 *   <li>占用床日：按床位使用记录（入科、转科、换床）计算每日 24 时在床人数。</li>
 *   <li>开放床位：当前未停用的床位（不追溯历史床位变动）。</li>
 * </ul>
 */
@Service
public class IpdStatsService {
    public record AdmissionRow(Long id, Long deptId, Long wardId, Long doctorId, LocalDateTime admittedAt, LocalDateTime dischargedAt, String status) {}
    public record StayRow(Long admissionId, Long deptId, Long wardId, LocalDateTime startAt, LocalDateTime endAt) {}
    public record WardBeds(Long wardId, int beds) {}

    public static class RawAdm {
        public Long id; public Long deptId; public Long wardId; public Long doctorId; public LocalDateTime admittedAt; public LocalDateTime dischargedAt;
        public String status;
    }
    public static class RawStay {
        public Long admissionId; public Long deptId; public Long wardId; public LocalDateTime startAt; public LocalDateTime endAt;
    }
    public static class RawBeds { public Long wardId; public Integer beds; }

    @Mapper
    public interface StatsMapper {
        /** 期间内入院或出院的住院记录，以及期末仍在院的记录（入院早于期末、未出院）。 */
        @Select("SELECT a.id, a.dept_id, a.ward_id, a.doctor_id, a.admitted_at, a.discharged_at, a.status FROM ipd_admission a "
                + "WHERE a.deleted = 0 AND a.status <> 'CANCELLED' AND a.admitted_at IS NOT NULL AND a.admitted_at < #{t} "
                + "AND (a.discharged_at IS NULL OR a.discharged_at >= #{f})")
        List<RawAdm> admissions(@Param("f") LocalDateTime from, @Param("t") LocalDateTime to);

        @Select("SELECT s.admission_id, s.dept_id, s.ward_id, s.start_at, s.end_at FROM ipd_bed_stay s "
                + "WHERE s.deleted = 0 AND s.start_at < #{t} AND (s.end_at IS NULL OR s.end_at > #{f})")
        List<RawStay> stays(@Param("f") LocalDateTime from, @Param("t") LocalDateTime to);

        @Select("SELECT ward_id, COUNT(*) AS beds FROM ipd_bed WHERE deleted = 0 AND status <> 'DISABLED' GROUP BY ward_id")
        List<RawBeds> openBeds();
    }

    private final StatsMapper stats;

    public IpdStatsService(StatsMapper stats) { this.stats = stats; }

    /** 与 [from, to) 有交集的住院记录（入院在期末之前、出院在期初之后或未出院）。 */
    public List<AdmissionRow> admissions(LocalDateTime from, LocalDateTime to) {
        return stats.admissions(from, to).stream()
                .map(r -> new AdmissionRow(r.id, r.deptId, r.wardId, r.doctorId, r.admittedAt, r.dischargedAt, r.status)).toList();
    }

    public List<StayRow> stays(LocalDateTime from, LocalDateTime to) {
        return stats.stays(from, to).stream().map(r -> new StayRow(r.admissionId, r.deptId, r.wardId, r.startAt, r.endAt)).toList();
    }

    public List<WardBeds> openBeds() {
        return stats.openBeds().stream().map(r -> new WardBeds(r.wardId, r.beds == null ? 0 : r.beds)).toList();
    }
}

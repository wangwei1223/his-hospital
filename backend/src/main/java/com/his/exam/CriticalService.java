package com.his.exam;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.exam.ExamEntities.ExamCritical;
import com.his.exam.ExamEntities.ExamOrder;
import com.his.exam.ExamEntities.ExamReport;
import com.his.exam.ExamEntities.ExamResult;
import com.his.ipd.AdmissionService;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.patient.Patient;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 危急值（EXM-04）。报告含危急结果时生成记录（更正报告生成新记录、旧的作废；报告撤回作废）：
 * <ul>
 *   <li>推送开单医生（门诊、住院医生站弹窗），住院患者同时通知所在病区护士（护士确认已知晓）；</li>
 *   <li>医生确认并填写处理措施；超过 exm.criticalAckMinutes 分钟（默认 10）未处理的提醒开单科室主任，列表标红；</li>
 *   <li>全过程（报告时间、护士知晓、医生处理、超时提醒）留痕。</li>
 * </ul>
 */
@Slf4j
@Service
public class CriticalService {
    private final ExamMappers.CriticalMapper criticals;
    private final ExamMappers.ResultMapper results;
    private final PatientService patients;
    private final DeptService depts;
    private final AdmissionService admissions;
    private final ParamService params;

    public CriticalService(ExamMappers.CriticalMapper criticals, ExamMappers.ResultMapper results, PatientService patients, DeptService depts,
                           AdmissionService admissions, ParamService params) {
        this.criticals = criticals; this.results = results; this.patients = patients; this.depts = depts; this.admissions = admissions;
        this.params = params;
    }

    /** role：本人收到这条提醒的身份（DOCTOR 开单医生 / NURSE 病区护士 / DIRECTOR 科室主任），全院列表为 null。 */
    public record CriticalVO(Long id, Long examOrderId, String reqNo, Long patientId, String patientName, String genderCode, String visitType,
                             Long visitId, String admissionNo, String bedNo, Long deptId, String deptName, String deptNameEn, Long wardId,
                             String wardName, String wardNameEn, String doctorName, String items, String itemsEn, LocalDateTime reportedAt,
                             LocalDateTime createdAt, String status, String nurseReadName, LocalDateTime nurseReadAt, String handledName,
                             LocalDateTime handledAt, String measure, LocalDateTime escalatedAt, boolean overdue, long waitMinutes,
                             String role) {}

    public record HandleForm(String measure) {}

    // ------------------------------------------------------------------ 生成（报告回传事务内）

    /** 保存报告后调用：作废这张执行单之前未处理的危急值；报告为危急时按本次报告生成新记录。 */
    void onReport(ExamOrder x, ExamReport r) {
        voidPending(x.getId(), "REPORT");
        if (!Integer.valueOf(1).equals(r.getCritical())) return;
        if (criticals.exists(new LambdaQueryWrapper<ExamCritical>().eq(ExamCritical::getReportId, r.getId())
                .eq(ExamCritical::getReportRevision, r.getRevision()))) return;
        List<ExamResult> rows = results.selectList(new LambdaQueryWrapper<ExamResult>().eq(ExamResult::getReportId, r.getId())
                .eq(ExamResult::getCritical, 1).orderByAsc(ExamResult::getSortNo));
        String items, itemsEn;
        if (rows.isEmpty()) {
            // 检查报告（无结果行）：用诊断意见
            String imp = r.getImpression() == null || r.getImpression().isBlank() ? r.getFindings() : r.getImpression();
            items = imp == null ? "危急值" : imp;
            itemsEn = items;
        } else {
            items = rows.stream().map(c -> line(c.getName(), c)).collect(Collectors.joining("；"));
            itemsEn = rows.stream().map(c -> line(c.getNameEn() == null ? c.getName() : c.getNameEn(), c)).collect(Collectors.joining("; "));
        }
        ExamCritical c = new ExamCritical();
        c.setExamOrderId(x.getId());
        c.setReportId(r.getId());
        c.setReportRevision(r.getRevision());
        c.setReqNo(x.getReqNo());
        c.setPatientId(x.getPatientId());
        c.setVisitType(x.getVisitType());
        c.setVisitId(x.getVisitId());
        c.setDeptId(x.getDeptId());
        c.setDoctorId(x.getDoctorId());
        c.setDoctorName(x.getDoctorName());
        if ("IPD".equals(x.getVisitType()) && x.getVisitId() != null) {
            try { c.setWardId(admissions.get(x.getVisitId()).getWardId()); }
            catch (RuntimeException e) { log.warn("危急值取病区失败 reqNo={}：{}", x.getReqNo(), e.getMessage()); }
        }
        c.setItems(cut(items, 500));
        c.setItemsEn(cut(itemsEn, 1000));
        c.setReportedAt(r.getReportedAt() == null ? LocalDateTime.now() : r.getReportedAt());
        c.setStatus(ExamCritical.PENDING);
        criticals.insert(c);
        log.info("危急值 reqNo={} doctor={} items={}", x.getReqNo(), x.getDoctorName(), c.getItems());
    }

    /** 报告撤回（撤销执行）：未处理的危急值作废。 */
    void onWithdrawn(ExamOrder x) { voidPending(x.getId(), "WITHDRAWN"); }

    private void voidPending(Long orderId, String why) {
        for (ExamCritical c : criticals.selectList(new LambdaQueryWrapper<ExamCritical>().eq(ExamCritical::getExamOrderId, orderId)
                .eq(ExamCritical::getStatus, ExamCritical.PENDING))) {
            c.setStatus(ExamCritical.VOID);
            c.setMeasure(why);
            criticals.updateById(c);
        }
    }

    private static String line(String name, ExamResult c) {
        StringBuilder b = new StringBuilder(name == null ? "" : name).append(' ').append(c.getValue() == null ? "" : c.getValue());
        if (c.getUnit() != null && !c.getUnit().isBlank()) b.append(' ').append(c.getUnit());
        if (c.getFlag() != null && !c.getFlag().isBlank()) b.append(' ').append(c.getFlag());
        return b.toString();
    }

    // ------------------------------------------------------------------ 提醒与处理

    /** 当前用户需要处理 / 知晓的危急值（医生站、护士站弹窗轮询）。 */
    public List<CriticalVO> mine() {
        SessionUser u = CurrentUser.get();
        Long sid = u.staffId();
        Map<Long, String> roles = new LinkedHashMap<>();
        List<ExamCritical> found = new ArrayList<>();
        if (sid != null && u.has("exam:critical:handle")) {
            for (ExamCritical c : criticals.selectList(new LambdaQueryWrapper<ExamCritical>().eq(ExamCritical::getStatus, ExamCritical.PENDING)
                    .eq(ExamCritical::getDoctorId, sid))) { roles.put(c.getId(), "DOCTOR"); found.add(c); }
            List<Long> directed = depts.list(null, true).stream().filter(d -> sid.equals(d.getDirectorId())).map(Dept::getId).toList();
            if (!directed.isEmpty()) {
                for (ExamCritical c : criticals.selectList(new LambdaQueryWrapper<ExamCritical>().eq(ExamCritical::getStatus, ExamCritical.PENDING)
                        .isNotNull(ExamCritical::getEscalatedAt).in(ExamCritical::getDeptId, directed))) {
                    if (roles.putIfAbsent(c.getId(), "DIRECTOR") == null) found.add(c);
                }
            }
        }
        // 病区护士（有执行医嘱权限；住院医生也有病区权限，不按护士提醒）
        if (u.has("ipd:exec") && u.scopeDeptIds() != null && !u.scopeDeptIds().isEmpty()) {
            for (ExamCritical c : criticals.selectList(new LambdaQueryWrapper<ExamCritical>().eq(ExamCritical::getStatus, ExamCritical.PENDING)
                    .isNull(ExamCritical::getNurseReadAt).in(ExamCritical::getWardId, u.scopeDeptIds()))) {
                if (roles.putIfAbsent(c.getId(), "NURSE") == null) found.add(c);
            }
        }
        found.sort(Comparator.comparing(ExamCritical::getCreatedAt));
        return toVOs(found, roles);
    }

    /** 医生确认并填写处理措施（开单医生或开单科室主任）。 */
    @Transactional
    public CriticalVO handle(Long id, HandleForm f) {
        ExamCritical c = get(id);
        SessionUser u = CurrentUser.get();
        Long sid = u.staffId();
        boolean director = sid != null && c.getDeptId() != null && sid.equals(dept(c.getDeptId()).map(Dept::getDirectorId).orElse(null));
        if (sid == null || (!sid.equals(c.getDoctorId()) && !director)) throw new BizException(HttpStatus.FORBIDDEN, "crit.notYours");
        if (!ExamCritical.PENDING.equals(c.getStatus())) throw new BizException("crit.notPending");
        String m = f == null || f.measure() == null ? null : f.measure().trim();
        if (m == null || m.isEmpty()) throw new BizException("crit.measureRequired");
        c.setStatus(ExamCritical.HANDLED);
        c.setHandledBy(u.userId());
        c.setHandledName(u.displayName());
        c.setHandledAt(LocalDateTime.now());
        c.setMeasure(cut(m, 500));
        if (criticals.updateById(c) != 1) throw new BizException("error.concurrentUpdate");
        return toVOs(List.of(get(id)), Map.of()).getFirst();
    }

    /** 病区护士确认已知晓（不代替医生处理）。 */
    @Transactional
    public CriticalVO nurseRead(Long id) {
        ExamCritical c = get(id);
        SessionUser u = CurrentUser.get();
        if (!u.has("ipd:exec") || c.getWardId() == null || u.scopeDeptIds() == null || !u.scopeDeptIds().contains(c.getWardId()))
            throw new BizException(HttpStatus.FORBIDDEN, "crit.notYours");
        if (c.getNurseReadAt() == null) {
            c.setNurseReadBy(u.userId());
            c.setNurseReadName(u.displayName());
            c.setNurseReadAt(LocalDateTime.now());
            if (criticals.updateById(c) != 1) throw new BizException("error.concurrentUpdate");
        }
        return toVOs(List.of(get(id)), Map.of()).getFirst();
    }

    /** 危急值登记本（全院 / 本人数据范围）。overdue：只看超时未处理的。 */
    public PageResult<CriticalVO> page(PageQuery q, String status, Boolean overdue, LocalDate from, LocalDate to, String keyword) {
        LambdaQueryWrapper<ExamCritical> w = new LambdaQueryWrapper<ExamCritical>()
                .eq(status != null && !status.isBlank(), ExamCritical::getStatus, status)
                .ge(from != null, ExamCritical::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, ExamCritical::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(ExamCritical::getCreatedAt);
        if (Boolean.TRUE.equals(overdue)) w.eq(ExamCritical::getStatus, ExamCritical.PENDING).isNotNull(ExamCritical::getEscalatedAt);
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            List<Long> pids = patients.search(new PageQuery(), k).records().stream().map(x -> x.id()).toList();
            w.and(x -> {
                x.eq(ExamCritical::getReqNo, k).or().like(ExamCritical::getDoctorName, k);
                if (!pids.isEmpty()) x.or().in(ExamCritical::getPatientId, pids);
            });
        }
        // 有数据范围的（科室医生、病区护士）只看自己科室 / 病区；院领导、医务科看全院
        SessionUser u = CurrentUser.get();
        if (u.scopeDeptIds() != null && !u.scopeDeptIds().isEmpty() && !u.has("ipd:admit")) {
            Set<Long> scope = u.scopeDeptIds();
            w.and(x -> x.in(ExamCritical::getDeptId, scope).or().in(ExamCritical::getWardId, scope));
        }
        Page<ExamCritical> p = criticals.selectPage(q.toPage(), w);
        return PageResult.of(p, toVOs(p.getRecords(), Map.of()));
    }

    /** 每分钟：超时未处理的标记"已提醒科室主任"。 */
    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void escalate() {
        try {
            int n = criticals.escalate(LocalDateTime.now().minusMinutes(ackMinutes()));
            if (n > 0) log.warn("危急值超时未处理，已提醒科室主任：{} 条", n);
        } catch (RuntimeException e) {
            log.warn("危急值超时检查失败：{}", e.getMessage());
        }
    }

    int ackMinutes() { return Math.max(1, params.getInt("exm.criticalAckMinutes", 10)); }

    // ------------------------------------------------------------------ 工具

    private ExamCritical get(Long id) {
        ExamCritical c = criticals.selectById(id);
        if (c == null) throw BizException.notFound("critical");
        return c;
    }

    private Optional<Dept> dept(Long id) {
        try { return Optional.of(depts.get(id)); } catch (BizException e) { return Optional.empty(); }
    }

    private List<CriticalVO> toVOs(List<ExamCritical> list, Map<Long, String> roles) {
        if (list.isEmpty()) return List.of();
        Map<Long, Patient> pm = patients.mapByIds(list.stream().map(ExamCritical::getPatientId).distinct().toList());
        List<Long> ipd = list.stream().filter(c -> "IPD".equals(c.getVisitType()) && c.getVisitId() != null).map(ExamCritical::getVisitId).distinct().toList();
        Map<Long, AdmissionService.AdmissionVO> am = ipd.isEmpty() ? Map.of() : admissions.views(ipd).stream()
                .collect(Collectors.toMap(AdmissionService.AdmissionVO::id, a -> a, (a, b) -> a));
        Map<Long, Optional<Dept>> dm = new HashMap<>();
        int ack = ackMinutes();
        LocalDateTime now = LocalDateTime.now();
        List<CriticalVO> out = new ArrayList<>();
        for (ExamCritical c : list) {
            Patient p = pm.get(c.getPatientId());
            AdmissionService.AdmissionVO a = c.getVisitId() == null ? null : am.get(c.getVisitId());
            Dept d = c.getDeptId() == null ? null : dm.computeIfAbsent(c.getDeptId(), this::dept).orElse(null);
            Dept wd = c.getWardId() == null ? null : dm.computeIfAbsent(c.getWardId(), this::dept).orElse(null);
            LocalDateTime end = c.getHandledAt() != null ? c.getHandledAt() : now;
            long wait = java.time.Duration.between(c.getCreatedAt(), end).toMinutes();
            boolean overdue = c.getEscalatedAt() != null || (ExamCritical.PENDING.equals(c.getStatus()) && wait >= ack)
                    || (c.getHandledAt() != null && wait >= ack);
            out.add(new CriticalVO(c.getId(), c.getExamOrderId(), c.getReqNo(), c.getPatientId(), p == null ? null : p.getName(),
                    p == null ? null : p.getGenderCode(), c.getVisitType(), c.getVisitId(), a == null ? null : a.admissionNo(),
                    a == null ? null : a.bedNo(), c.getDeptId(), d == null ? null : d.getName(), d == null ? null : d.getNameEn(), c.getWardId(),
                    wd == null ? null : wd.getName(), wd == null ? null : wd.getNameEn(), c.getDoctorName(), c.getItems(), c.getItemsEn(),
                    c.getReportedAt(), c.getCreatedAt(), c.getStatus(), c.getNurseReadName(), c.getNurseReadAt(), c.getHandledName(),
                    c.getHandledAt(), ExamCritical.VOID.equals(c.getStatus()) ? null : c.getMeasure(), c.getEscalatedAt(), overdue, wait,
                    roles.get(c.getId())));
        }
        return out;
    }

    private static String cut(String s, int n) { return s == null || s.length() <= n ? s : s.substring(0, n); }
}

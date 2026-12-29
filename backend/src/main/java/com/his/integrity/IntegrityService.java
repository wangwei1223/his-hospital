package com.his.integrity;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.audit.AuditChainService;
import com.his.audit.AuditLogMapper;
import com.his.audit.AuditService;
import com.his.integrity.IntegrityEntities.CheckRun;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 完整性校验：审计日志哈希链 + 各类单据封签。每日 02:40 自动校验，审计管理员可随时手工校验；结果留存并记审计。
 * 首次启动（本功能上线）时为存量终态单据补建封签基线，之后再出现无封签的终态单据即为异常。
 */
@Slf4j
@Service
@Order(20)
public class IntegrityService implements ApplicationRunner {
    private final SealService seals;
    private final AuditChainService chain;
    private final AuditLogMapper auditLogs;
    private final IntegrityMappers.CheckRunMapper runs;
    private final AuditService audit;
    private final JsonMapper json;

    public IntegrityService(SealService seals, AuditChainService chain, AuditLogMapper auditLogs,
                            IntegrityMappers.CheckRunMapper runs, AuditService audit, JsonMapper json) {
        this.seals = seals; this.chain = chain; this.auditLogs = auditLogs; this.runs = runs; this.audit = audit; this.json = json;
    }

    /** 链尾回退：本次链尾比上次校验时短，或上次校验时的链尾那条摘要变了（整段重写）。 */
    public record Rewind(Long lastCheckedSeq, String reason) {}

    public record CheckResult(String runId, String kind, boolean ok, LocalDateTime startedAt, LocalDateTime finishedAt,
                              AuditChainService.ChainReport audit, Rewind rewind, List<SealService.Report> seals) {}

    public record RunRow(String id, String kind, boolean ok, LocalDateTime startedAt, LocalDateTime finishedAt,
                         String operatorName, Map<String, Object> summary) {}

    @Override
    public void run(ApplicationArguments args) {
        try {
            baselineOnce();
        } catch (RuntimeException e) {
            log.error("封签基线补建失败", e);
        }
    }

    void baselineOnce() {
        if (runs.exists(new LambdaQueryWrapper<CheckRun>().eq(CheckRun::getKind, CheckRun.BASELINE))) return;
        LocalDateTime start = LocalDateTime.now();
        Map<String, Object> summary = new LinkedHashMap<>();
        for (String t : seals.types()) summary.put(t, seals.baseline(t));
        AuditLogMapper.ChainHead head = chain.head();
        CheckRun r = newRun(CheckRun.BASELINE, start, true, head, summary, null);
        runs.insert(r);
        log.info("封签基线已补建：{}", summary);
        audit.record(null, "system", null, "INTEGRITY_BASELINE", "INTEGRITY", "CHECK_RUN", String.valueOf(r.getId()),
                json.writeValueAsString(summary), true, null);
    }

    @Scheduled(cron = "0 40 2 * * *")
    public void nightly() {
        try {
            CheckResult r = check(CheckRun.NIGHTLY);
            if (!r.ok()) log.error("每日完整性校验发现异常 run={}", r.runId());
        } catch (RuntimeException e) {
            log.error("每日完整性校验失败", e);
        }
    }

    public CheckResult check(String kind) {
        LocalDateTime start = LocalDateTime.now();
        AuditChainService.ChainReport ar = chain.verify();
        Rewind rewind = rewind(ar);
        List<SealService.Report> reports = new ArrayList<>();
        for (String t : seals.types()) reports.add(seals.verifyAll(t));
        boolean ok = ar.ok() && rewind == null && reports.stream().allMatch(x -> x.tampered() == 0 && x.unsealed() == 0);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("auditChecked", ar.checked());
        summary.put("auditBreaks", ar.breakCount() + (rewind == null ? 0 : 1));
        summary.put("auditLegacy", ar.legacy());
        for (SealService.Report x : reports)
            summary.put(x.bizType(), Map.of("checked", x.checked(), "ok", x.ok(), "tampered", x.tampered(), "unsealed", x.unsealed()));
        SessionUser u = CurrentUser.getOrNull();
        CheckRun run = newRun(kind, start, ok, new AuditLogMapper.ChainHead(ar.headSeq(), ar.headHash(), ar.chainStartedAt()), summary, u);
        runs.insert(run);
        String detail = json.writeValueAsString(summary);
        if (u == null) audit.record(null, "system", null, "INTEGRITY_CHECK", "INTEGRITY", "CHECK_RUN", String.valueOf(run.getId()), detail, ok, ok ? null : "integrity anomalies");
        else audit.record("INTEGRITY_CHECK", "INTEGRITY", "CHECK_RUN", String.valueOf(run.getId()), detail, ok, ok ? null : "integrity anomalies");
        return new CheckResult(String.valueOf(run.getId()), kind, ok, start, run.getFinishedAt(), ar, rewind, reports);
    }

    private Rewind rewind(AuditChainService.ChainReport ar) {
        CheckRun prev = runs.selectOne(new LambdaQueryWrapper<CheckRun>().isNotNull(CheckRun::getAuditLastSeq)
                .orderByDesc(CheckRun::getStartedAt).last("LIMIT 1"));
        if (prev == null || prev.getAuditLastSeq() == null || prev.getAuditLastSeq() == 0) return null;
        if (ar.headSeq() < prev.getAuditLastSeq()) return new Rewind(prev.getAuditLastSeq(), "SHORTER");
        var row = auditLogs.selectOne(new LambdaQueryWrapper<com.his.audit.AuditLog>()
                .eq(com.his.audit.AuditLog::getChainSeq, prev.getAuditLastSeq()));
        if (row == null || !String.valueOf(prev.getAuditLastHash()).equals(row.getRowHash()))
            return new Rewind(prev.getAuditLastSeq(), "REWRITTEN");
        return null;
    }

    @SuppressWarnings("unchecked")
    public List<RunRow> recentRuns(int limit) {
        return runs.selectList(new LambdaQueryWrapper<CheckRun>().orderByDesc(CheckRun::getStartedAt)
                        .last("LIMIT " + Math.max(1, Math.min(limit, 100))))
                .stream().map(r -> new RunRow(String.valueOf(r.getId()), r.getKind(), Integer.valueOf(1).equals(r.getOk()),
                        r.getStartedAt(), r.getFinishedAt(), r.getOperatorName(),
                        r.getSummary() == null ? Map.of() : json.readValue(r.getSummary(), LinkedHashMap.class)))
                .toList();
    }

    private CheckRun newRun(String kind, LocalDateTime start, boolean ok, AuditLogMapper.ChainHead head,
                            Map<String, Object> summary, SessionUser u) {
        CheckRun r = new CheckRun();
        r.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
        r.setOrgId(u == null ? 1L : u.orgId());
        r.setKind(kind);
        r.setStartedAt(start);
        r.setFinishedAt(LocalDateTime.now());
        r.setOk(ok ? 1 : 0);
        r.setAuditLastSeq(head == null ? null : head.lastSeq());
        r.setAuditLastHash(head == null ? null : head.lastHash());
        r.setSummary(json.writeValueAsString(summary));
        if (u != null) { r.setOperatorId(u.userId()); r.setOperatorName(u.displayName()); }
        r.setCreatedAt(LocalDateTime.now());
        return r;
    }
}

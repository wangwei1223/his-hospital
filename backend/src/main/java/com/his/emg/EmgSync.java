package com.his.emg;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.emg.EmgEntities.*;
import com.his.emg.EmgPayload.Snapshot;
import com.his.emg.EmgPayload.Upload;
import com.his.emg.EmgPayload.UploadResult;
import com.his.system.service.EmergencyAccountService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 应急服务器侧同步（EMG-01）：定时（his.emg.sync-minutes）或手动从主系统拉取快照，整表替换本地快照并同步应急账号；
 * 上传（EMG-03）时把选中的收费单推送到主系统。主系统不可达时保留上一次快照继续使用。
 */
@Service
public class EmgSync {
    private static final Logger log = LoggerFactory.getLogger(EmgSync.class);
    public static final String PERM_PREFIX = "emg:local";

    public record Status(String mode, String serverCode, String mainUrl, boolean keyReady, int syncMinutes, LocalDateTime lastOkAt,
                         LocalDateTime snapshotAt, String lastCounts, LocalDateTime lastFailAt, String lastError, boolean syncing) {}

    private final EmgProps props;
    private final JsonMapper json;
    private final TransactionTemplate tx;
    private final EmergencyAccountService accounts;
    private final SnapDeptMapper depts;
    private final SnapStaffMapper staff;
    private final SnapDictMapper dicts;
    private final SnapItemMapper items;
    private final SnapStockMapper stock;
    private final SnapPatientMapper patients;
    private final SnapScheduleMapper schedules;
    private final SyncLogMapper logs;
    private final com.his.org.InstitutionService institution;
    private final com.his.common.i18n.Messages messages;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile LocalDateTime lastAttempt;

    public EmgSync(EmgProps props, JsonMapper json, TransactionTemplate tx, EmergencyAccountService accounts, SnapDeptMapper depts, SnapStaffMapper staff,
                   SnapDictMapper dicts, SnapItemMapper items, SnapStockMapper stock, SnapPatientMapper patients, SnapScheduleMapper schedules,
                   SyncLogMapper logs, com.his.org.InstitutionService institution,
                   com.his.common.i18n.Messages messages) {
        this.props = props; this.json = json; this.tx = tx; this.accounts = accounts; this.depts = depts; this.staff = staff; this.dicts = dicts;
        this.items = items; this.stock = stock; this.patients = patients; this.schedules = schedules; this.logs = logs;
        this.institution = institution; this.messages = messages;
    }

    private String url(String path) {
        String base = props.mainUrl() == null ? "" : props.mainUrl().trim();
        if (base.isEmpty()) throw new BizException("emg.noMainUrl");
        return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + path;
    }

    private void requireReady() {
        if (!props.emergency()) throw new BizException("emg.notEmergency");
        if (!props.keyReady()) throw new BizException("emg.noKey");
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 20_000)
    public void tick() {
        if (!props.emergency() || !props.keyReady() || props.syncEvery() == 0 || props.mainUrl() == null || props.mainUrl().isBlank()) return;
        if (lastAttempt != null && lastAttempt.plusMinutes(props.syncEvery()).isAfter(LocalDateTime.now())) return;
        try { pull(); } catch (RuntimeException e) { log.info("Emergency sync failed: {}", e.getMessage()); }
    }

    /** 拉取快照并替换本地数据，返回各类数量。 */
    public String pull() {
        requireReady();
        if (!running.compareAndSet(false, true)) throw new BizException("emg.syncRunning");
        lastAttempt = LocalDateTime.now();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url("/api/public/emg/snapshot?code=" + props.serverCode())))
                    .timeout(Duration.ofSeconds(120)).header(EmgPayload.KEY_HEADER, props.key()).header("Accept-Language", "zh-CN").GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode() + " " + brief(res.body()));
            Map<?, ?> wrap = json.readValue(res.body(), Map.class);
            Snapshot s = json.convertValue(wrap.get("data"), Snapshot.class);
            tx.executeWithoutResult(st -> apply(s));
            record("SNAPSHOT_PULLED", true, s.generatedAt(), s.counts(), null);
            return s.counts();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            record("SNAPSHOT_PULLED", false, null, null, "interrupted");
            throw new BizException("emg.syncFailed", "interrupted");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            record("SNAPSHOT_PULLED", false, null, null, reason(e, true));
            throw new BizException("emg.syncFailed", brief(reason(e, false)));
        } finally {
            running.set(false);
        }
    }

    void apply(Snapshot s) {
        depts.clear(); staff.clear(); dicts.clear(); items.clear(); stock.clear(); patients.clear(); schedules.clear();
        s.depts().forEach(depts::insert);
        s.staff().forEach(staff::insert);
        s.dicts().forEach(dicts::insert);
        s.items().forEach(i -> { i.setId(null); items.insert(i); });
        s.stock().forEach(i -> { i.setId(null); stock.insert(i); });
        s.patients().forEach(patients::insert);
        s.schedules().forEach(schedules::insert);
        institution.copyFrom(s.institution());
        EmergencyAccountService.ApplyResult r = accounts.apply(s.accounts(), PERM_PREFIX);
        log.info("Emergency snapshot applied: {}; accounts {}", s.counts(), r);
    }

    /** 把上传数据推送到主系统。 */
    public UploadResult send(Upload u) {
        requireReady();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url("/api/public/emg/upload"))).timeout(Duration.ofSeconds(60))
                    .header(EmgPayload.KEY_HEADER, props.key()).header("Content-Type", "application/json").header("Accept-Language", "zh-CN")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(u), StandardCharsets.UTF_8)).build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode() + " " + brief(res.body()));
            Map<?, ?> wrap = json.readValue(res.body(), Map.class);
            UploadResult r = json.convertValue(wrap.get("data"), UploadResult.class);
            record("UPLOAD_SENT", r.conflicts().isEmpty(), null, "accepted=" + r.accepted() + ",duplicates=" + r.duplicates() + ",conflicts=" + r.conflicts().size(),
                    r.conflicts().isEmpty() ? u.batchNo() : u.batchNo() + " " + String.join(",", r.conflicts()));
            return r;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("emg.uploadFailed", "interrupted");
        } catch (Exception e) {
            record("UPLOAD_SENT", false, null, null, u.batchNo() + " " + reason(e, true));
            throw new BizException("emg.uploadFailed", brief(reason(e, false)));
        }
    }

    /** 连接不上 / 超时给出可读原因，其他异常取异常信息。
     *  stored = true：写入同步记录的文字，固定用系统默认语言（定时同步没有请求语言，DEF-032）；false：提示给当前用户，用请求语言。 */
    String reason(Exception e, boolean stored) {
        for (Throwable c = e; c != null; c = c.getCause())
            if (c instanceof java.net.ConnectException || c instanceof java.net.http.HttpTimeoutException || c instanceof java.net.UnknownHostException
                    || c instanceof java.nio.channels.UnresolvedAddressException)
                return stored ? messages.getDefault("emg.mainUnreachable") : messages.get("emg.mainUnreachable");
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static String brief(String s) { return s == null ? "" : s.length() > 200 ? s.substring(0, 200) : s; }

    private void record(String kind, boolean ok, LocalDateTime generatedAt, String counts, String message) {
        SyncLog l = new SyncLog();
        l.setKind(kind); l.setServerCode(props.serverCode()); l.setOk(ok ? 1 : 0); l.setGeneratedAt(generatedAt); l.setCounts(counts);
        l.setMessage(message == null ? null : brief(message));
        logs.insert(l);
    }

    public Status status() {
        SyncLog ok = logs.selectOne(new LambdaQueryWrapper<SyncLog>().eq(SyncLog::getKind, "SNAPSHOT_PULLED").eq(SyncLog::getOk, 1)
                .orderByDesc(SyncLog::getCreatedAt).last("LIMIT 1"));
        SyncLog bad = logs.selectOne(new LambdaQueryWrapper<SyncLog>().eq(SyncLog::getKind, "SNAPSHOT_PULLED").eq(SyncLog::getOk, 0)
                .orderByDesc(SyncLog::getCreatedAt).last("LIMIT 1"));
        boolean failLatest = bad != null && (ok == null || bad.getCreatedAt().isAfter(ok.getCreatedAt()));
        return new Status(props.emergency() ? "EMERGENCY" : "MAIN", props.serverCode(), props.mainUrl(), props.keyReady(), props.syncEvery(),
                ok == null ? null : ok.getCreatedAt(), ok == null ? null : ok.getGeneratedAt(), ok == null ? null : ok.getCounts(),
                failLatest ? bad.getCreatedAt() : null, failLatest ? bad.getMessage() : null, running.get());
    }

    public List<SyncLog> recent(int n) {
        return logs.selectList(new LambdaQueryWrapper<SyncLog>().orderByDesc(SyncLog::getCreatedAt).last("LIMIT " + Math.min(Math.max(n, 1), 200)));
    }
}

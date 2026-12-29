package com.his.emg;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.i18n.Messages;
import com.his.emg.EmgEntities.Batch;
import com.his.emg.EmgEntities.SyncLog;
import com.his.emg.EmgPayload.Snapshot;
import com.his.emg.EmgPayload.Upload;
import com.his.emg.EmgPayload.UploadResult;
import com.his.security.ClientInfo;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

/**
 * 离线应急（EMG）接口。
 * /api/public/emg：模式查询；主系统与应急服务器之间的快照、上传（同步密钥鉴权，不用登录）。
 * /api/emg/local：应急服务器上的挂号、收费、发药、上传（只在应急模式可用）。
 * /api/emg/admin：主系统上的回传处理与对账。
 */
@RestController
public class EmgController {
    public record ReasonForm(String reason) {}
    public record UploadForm(List<Long> billIds) {}
    public record ModeVO(String mode, String serverCode) {}
    public record SyncResult(String counts) {}

    private final EmgProps props;
    private final EmgMainService main;
    private final EmgSync sync;
    private final EmgLocalService local;
    private final EmgAdminService admin;
    private final EmgExport export;
    private final Messages messages;

    public EmgController(EmgProps props, EmgMainService main, EmgSync sync, EmgLocalService local, EmgAdminService admin, EmgExport export, Messages messages) {
        this.props = props; this.main = main; this.sync = sync; this.local = local; this.admin = admin; this.export = export; this.messages = messages;
    }

    // ---------------------------------------------------------------- 公开 / 服务器之间

    @GetMapping("/api/public/emg/mode")
    public ApiResult<ModeVO> mode() { return ApiResult.ok(new ModeVO(props.emergency() ? "EMERGENCY" : "MAIN", props.emergency() ? props.serverCode() : null)); }

    @GetMapping("/api/public/emg/snapshot")
    public ApiResult<Snapshot> snapshot(@RequestHeader(value = EmgPayload.KEY_HEADER, required = false) String key, @RequestParam String code) {
        return ApiResult.ok(main.snapshot(key, code, ClientInfo.ip()));
    }

    @PostMapping("/api/public/emg/upload")
    public ApiResult<UploadResult> upload(@RequestHeader(value = EmgPayload.KEY_HEADER, required = false) String key, @RequestBody Upload u) {
        return ApiResult.ok(main.receive(key, u, ClientInfo.ip()));
    }

    // ---------------------------------------------------------------- 应急服务器

    @GetMapping("/api/emg/local/status")
    @PreAuthorize("hasAuthority('emg:local')")
    public ApiResult<EmgSync.Status> status() { return ApiResult.ok(sync.status()); }

    @PostMapping("/api/emg/local/sync")
    @PreAuthorize("hasAuthority('emg:local:upload')")
    @Audited(action = "SYNC", module = "EMG", targetType = "EMG_SNAPSHOT")
    public ApiResult<SyncResult> syncNow() { return ApiResult.ok(new SyncResult(sync.pull())); }

    @GetMapping("/api/emg/local/logs")
    @PreAuthorize("hasAuthority('emg:local:upload')")
    public ApiResult<List<SyncLog>> localLogs() { return ApiResult.ok(sync.recent(50)); }

    @GetMapping("/api/emg/local/options")
    @PreAuthorize("hasAuthority('emg:local')")
    public ApiResult<EmgLocalService.Options> options() { return ApiResult.ok(local.options()); }

    @GetMapping("/api/emg/local/patients")
    @PreAuthorize("hasAnyAuthority('emg:local:reg', 'emg:local:charge')")
    public ApiResult<List<EmgLocalService.PatientHit>> patients(@RequestParam String keyword) { return ApiResult.ok(local.searchPatients(keyword)); }

    @GetMapping("/api/emg/local/schedules")
    @PreAuthorize("hasAuthority('emg:local:reg')")
    public ApiResult<List<EmgLocalService.ScheduleRow>> schedules(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(local.schedules(date));
    }

    @PostMapping("/api/emg/local/register")
    @PreAuthorize("hasAuthority('emg:local:reg')")
    @Audited(action = "REGISTER", module = "EMG", targetType = "EMG_VISIT")
    public ApiResult<EmgLocalService.BillVO> register(@RequestBody EmgLocalService.RegForm f) { return ApiResult.ok(local.register(f)); }

    @GetMapping("/api/emg/local/visits")
    @PreAuthorize("hasAuthority('emg:local:charge')")
    public ApiResult<List<EmgLocalService.VisitVO>> visits(@RequestParam(required = false) Long emgPatientId, @RequestParam(required = false) Long mainPatientId) {
        return ApiResult.ok(local.visitsToday(emgPatientId, mainPatientId));
    }

    @GetMapping("/api/emg/local/items")
    @PreAuthorize("hasAuthority('emg:local:charge')")
    public ApiResult<List<EmgLocalService.ItemHit>> items(@RequestParam String keyword, @RequestParam(required = false) String type) {
        return ApiResult.ok(local.searchItems(keyword, type));
    }

    @PostMapping("/api/emg/local/bills")
    @PreAuthorize("hasAuthority('emg:local:charge')")
    @Audited(action = "CHARGE", module = "EMG", targetType = "EMG_BILL")
    public ApiResult<EmgLocalService.BillVO> charge(@RequestBody EmgLocalService.ChargeForm f) { return ApiResult.ok(local.charge(f)); }

    @GetMapping("/api/emg/local/bills")
    @PreAuthorize("hasAuthority('emg:local')")
    public ApiResult<List<EmgLocalService.BillVO>> bills(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                                         @RequestParam(required = false) String status, @RequestParam(required = false) String keyword,
                                                         @RequestParam(required = false) String dispense, @RequestParam(required = false) Long pharmacyId) {
        return ApiResult.ok(local.list(date, status, keyword, dispense, pharmacyId));
    }

    @GetMapping("/api/emg/local/bills/{id}")
    @PreAuthorize("hasAuthority('emg:local')")
    public ApiResult<EmgLocalService.BillVO> bill(@PathVariable Long id) { return ApiResult.ok(local.detail(id)); }

    @PostMapping("/api/emg/local/bills/{id}/refund")
    @PreAuthorize("hasAuthority('emg:local:charge')")
    @Audited(action = "REFUND", module = "EMG", targetType = "EMG_BILL")
    public ApiResult<EmgLocalService.BillVO> refund(@PathVariable Long id, @RequestBody(required = false) ReasonForm f) {
        return ApiResult.ok(local.refund(id, f == null ? null : f.reason()));
    }

    @PostMapping("/api/emg/local/bills/{id}/dispense")
    @PreAuthorize("hasAuthority('emg:local:dispense')")
    @Audited(action = "DISPENSE", module = "EMG", targetType = "EMG_BILL")
    public ApiResult<EmgLocalService.BillVO> dispense(@PathVariable Long id, @RequestParam Long pharmacyId) { return ApiResult.ok(local.dispense(id, pharmacyId)); }

    @GetMapping("/api/emg/local/summary")
    @PreAuthorize("hasAnyAuthority('emg:local:charge', 'emg:local:upload')")
    public ApiResult<EmgLocalService.Summary> summary(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(local.summary(from, to));
    }

    @GetMapping("/api/emg/local/upload/pending")
    @PreAuthorize("hasAuthority('emg:local:upload')")
    public ApiResult<List<EmgLocalService.UploadRow>> pending() { return ApiResult.ok(local.pendingUpload()); }

    @GetMapping("/api/emg/local/upload/batches")
    @PreAuthorize("hasAuthority('emg:local:upload')")
    public ApiResult<List<Batch>> sent() { return ApiResult.ok(local.uploadHistory()); }

    @PostMapping("/api/emg/local/upload")
    @PreAuthorize("hasAuthority('emg:local:upload')")
    @Audited(action = "UPLOAD", module = "EMG", targetType = "EMG_BATCH")
    public ApiResult<EmgLocalService.UploadOutcome> uploadBills(@RequestBody UploadForm f) { return ApiResult.ok(local.upload(f == null ? null : f.billIds())); }

    // ---------------------------------------------------------------- 主系统：回传处理与对账

    @GetMapping("/api/emg/admin/servers")
    @PreAuthorize("hasAuthority('emg:admin')")
    public ApiResult<List<EmgAdminService.ServerRow>> servers() { return ApiResult.ok(admin.servers()); }

    @GetMapping("/api/emg/admin/logs")
    @PreAuthorize("hasAuthority('emg:admin')")
    public ApiResult<List<EmgAdminService.LogRow>> logs(@RequestParam(required = false) String serverCode) { return ApiResult.ok(admin.logs(serverCode, 200)); }

    @GetMapping("/api/emg/admin/batches")
    @PreAuthorize("hasAuthority('emg:admin')")
    public ApiResult<List<EmgAdminService.BatchRow>> batches(@RequestParam(required = false) String serverCode, @RequestParam(required = false) String status) {
        return ApiResult.ok(admin.batches(serverCode, status));
    }

    @GetMapping("/api/emg/admin/batches/{id}")
    @PreAuthorize("hasAuthority('emg:admin')")
    public ApiResult<EmgAdminService.BatchDetail> batch(@PathVariable Long id) { return ApiResult.ok(admin.detail(id)); }

    @PutMapping("/api/emg/admin/patients/{id}/resolve")
    @PreAuthorize("hasAuthority('emg:admin:post')")
    @Audited(action = "RESOLVE", module = "EMG", targetType = "EMG_PATIENT")
    public ApiResult<EmgAdminService.PatientCheck> resolve(@PathVariable Long id, @RequestBody EmgAdminService.ResolveForm f) {
        return ApiResult.ok(admin.resolve(id, f));
    }

    @PostMapping("/api/emg/admin/batches/{id}/post")
    @PreAuthorize("hasAuthority('emg:admin:post')")
    @Audited(action = "POST", module = "EMG", targetType = "EMG_BATCH")
    public ApiResult<EmgAdminService.PostResult> post(@PathVariable Long id) { return ApiResult.ok(admin.post(id)); }

    @GetMapping("/api/emg/admin/recon")
    @PreAuthorize("hasAuthority('emg:admin')")
    public ApiResult<EmgAdminService.Recon> recon(@RequestParam String serverCode) { return ApiResult.ok(admin.recon(serverCode)); }

    @GetMapping("/api/emg/admin/recon/export")
    @PreAuthorize("hasAuthority('emg:admin')")
    public ResponseEntity<byte[]> reconExport(@RequestParam String serverCode) {
        EmgAdminService.Recon r = admin.recon(serverCode);
        String name = messages.get("emg.x.reconFile", serverCode, LocalDate.now()) + ".xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(export.recon(r));
    }
}

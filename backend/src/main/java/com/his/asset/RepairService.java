package com.his.asset;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.asset.AssetEntities.Asset;
import com.his.asset.AssetEntities.Repair;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 设备维修：科室报修（或设备科直接登记）→ 设备科接单 → 维修完成登记（方式、费用、结果）。
 * 维修期间设备标记“维修中”；每台设备同时只能有一张未完成的报修单。维修费用只记录，不入账。
 */
@Service
public class RepairService {
    static final Set<String> MODES = Set.of("SELF", "VENDOR", "THIRD");
    private final AssetMappers.RepairMapper repairs;
    private final AssetMappers.AssetMapper assets;
    private final AssetAccess access;
    private final SeqService seq;

    public RepairService(AssetMappers.RepairMapper repairs, AssetMappers.AssetMapper assets, AssetAccess access, SeqService seq) {
        this.repairs = repairs; this.assets = assets; this.access = access; this.seq = seq;
    }

    public record ReportForm(Long assetId, String faultDesc, String contact, Boolean urgent) {}
    public record FinishForm(String repairer, String repairMode, String vendorName, BigDecimal cost, String resultDesc, LocalDateTime finishedAt) {}
    public record RepairVO(Long id, String repairNo, Long assetId, String assetNo, String assetName, String model, Long deptId, String deptName,
                           String status, boolean urgent, String faultDesc, String contact, String reporterName, LocalDateTime reportedAt,
                           String accepterName, LocalDateTime acceptedAt, String repairer, String repairMode, String vendorName, BigDecimal cost,
                           String resultDesc, LocalDateTime finishedAt, String finisherName, String cancelReason, Double downtimeHours) {}
    public record Stats(long reported, long repairing, long done, BigDecimal cost, double downtimeHours) {}
    public record RepairPage(PageResult<RepairVO> page, Stats stats) {}

    static RepairVO toVO(Repair r, Asset a, AssetAccess access) {
        Double hours = null;
        if (Repair.DONE.equals(r.getStatus()) && r.getFinishedAt() != null)
            hours = Math.round(Duration.between(r.getReportedAt(), r.getFinishedAt()).toMinutes() / 6.0) / 10.0;
        else if (!Repair.CANCELLED.equals(r.getStatus()))
            hours = Math.round(Duration.between(r.getReportedAt(), LocalDateTime.now()).toMinutes() / 6.0) / 10.0;
        return new RepairVO(r.getId(), r.getRepairNo(), r.getAssetId(), a == null ? null : a.getAssetNo(), a == null ? null : AssetService.label(a),
                a == null ? null : a.getModel(), r.getDeptId(), access.deptLabel(r.getDeptId()), r.getStatus(), r.getUrgent() != null && r.getUrgent() == 1,
                r.getFaultDesc(), r.getContact(), r.getReporterName(), r.getReportedAt(), r.getAccepterName(), r.getAcceptedAt(), r.getRepairer(),
                r.getRepairMode(), r.getVendorName(), r.getCost(), r.getResultDesc(), r.getFinishedAt(), r.getFinisherName(), r.getCancelReason(), hours);
    }

    Repair load(Long id) {
        Repair r = id == null ? null : repairs.selectById(id);
        if (r == null) throw BizException.notFound("repair");
        return r;
    }

    Asset asset(Long id) {
        Asset a = id == null ? null : assets.selectById(id);
        if (a == null) throw BizException.notFound("asset");
        return a;
    }

    /** 报修。deptSide = 科室一侧（设备须在数据范围内的科室使用中）。 */
    @Transactional
    public RepairVO report(ReportForm f, boolean deptSide) {
        Asset a = asset(f.assetId());
        if (Asset.SCRAPPED.equals(a.getStatus())) throw new BizException("asset.scrapped", a.getAssetNo());
        if (deptSide) {
            if (a.getUseDeptId() == null || !access.allowed(a.getUseDeptId())) throw new BizException(HttpStatus.FORBIDDEN, "asset.noAccess");
        }
        String fault = AssetAccess.trim(f.faultDesc(), 500);
        if (fault == null) throw new BizException("asset.faultRequired");
        if (repairs.selectCount(new LambdaQueryWrapper<Repair>().eq(Repair::getAssetId, a.getId())
                .in(Repair::getStatus, Repair.REPORTED, Repair.REPAIRING)) > 0) throw new BizException("asset.repairOpen", a.getAssetNo());
        Repair r = new Repair();
        r.setRepairNo(seq.next("EQP_REPAIR_NO"));
        r.setAssetId(a.getId());
        r.setDeptId(a.getUseDeptId() != null ? a.getUseDeptId() : access.manageDeptId());
        r.setStatus(Repair.REPORTED);
        r.setUrgent(Boolean.TRUE.equals(f.urgent()) ? 1 : 0);
        r.setFaultDesc(fault);
        r.setContact(AssetAccess.trim(f.contact(), 50));
        var u = CurrentUser.get();
        r.setReporterId(u.userId());
        r.setReporterName(u.displayName());
        r.setReportedAt(LocalDateTime.now());
        repairs.insert(r);
        a.setRepairing(1);
        if (assets.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(r, a, access);
    }

    @Transactional
    public RepairVO accept(Long id) {
        Repair r = load(id);
        if (!Repair.REPORTED.equals(r.getStatus())) throw new BizException("asset.repairBadStatus", r.getRepairNo());
        r.setStatus(Repair.REPAIRING);
        r.setAccepterName(CurrentUser.get().displayName());
        r.setAcceptedAt(LocalDateTime.now());
        if (repairs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(r, asset(r.getAssetId()), access);
    }

    /** 完成登记；未接单的直接完成也可以（接单时间记为完成时间）。 */
    @Transactional
    public RepairVO finish(Long id, FinishForm f) {
        Repair r = load(id);
        if (!Repair.REPORTED.equals(r.getStatus()) && !Repair.REPAIRING.equals(r.getStatus()))
            throw new BizException("asset.repairBadStatus", r.getRepairNo());
        String mode = f.repairMode();
        if (mode == null || !MODES.contains(mode)) throw new BizException("asset.repairModeRequired");
        String vendor = AssetAccess.trim(f.vendorName(), 100);
        if (!"SELF".equals(mode) && vendor == null) throw new BizException("asset.vendorRequired");
        BigDecimal cost = f.cost() == null ? BigDecimal.ZERO : f.cost();
        if (cost.signum() < 0 || cost.stripTrailingZeros().scale() > 2) throw new BizException("asset.costInvalid");
        String result = AssetAccess.trim(f.resultDesc(), 500);
        if (result == null) throw new BizException("asset.resultRequired");
        LocalDateTime at = f.finishedAt() == null ? LocalDateTime.now() : f.finishedAt();
        if (at.isAfter(LocalDateTime.now().plusMinutes(5))) throw new BizException("asset.finishFuture");
        if (at.isBefore(r.getReportedAt())) throw new BizException("asset.finishBeforeReport");
        var u = CurrentUser.get();
        if (r.getAcceptedAt() == null) {
            r.setAccepterName(u.displayName());
            r.setAcceptedAt(at);
        }
        r.setStatus(Repair.DONE);
        r.setRepairer(AssetAccess.trim(f.repairer(), 50));
        r.setRepairMode(mode);
        r.setVendorName("SELF".equals(mode) ? null : vendor);
        r.setCost(cost);
        r.setResultDesc(result);
        r.setFinishedAt(at);
        r.setFinisherName(u.displayName());
        if (repairs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        Asset a = asset(r.getAssetId());
        a.setRepairing(0);
        if (assets.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(r, a, access);
    }

    /** 撤销报修：设备科任意未完成单；科室一侧只能撤销本人提交且未接单的。 */
    @Transactional
    public RepairVO cancel(Long id, String reason, boolean deptSide) {
        Repair r = load(id);
        String why = AssetAccess.trim(reason, 200);
        if (why == null) throw new BizException("asset.reasonRequired");
        if (deptSide) {
            if (!access.allowed(r.getDeptId())) throw new BizException(HttpStatus.FORBIDDEN, "asset.noAccess");
            if (!Repair.REPORTED.equals(r.getStatus())) throw new BizException("asset.repairAccepted", r.getRepairNo());
        } else if (!Repair.REPORTED.equals(r.getStatus()) && !Repair.REPAIRING.equals(r.getStatus()))
            throw new BizException("asset.repairBadStatus", r.getRepairNo());
        r.setStatus(Repair.CANCELLED);
        r.setCancelReason(why);
        if (repairs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        Asset a = asset(r.getAssetId());
        a.setRepairing(0);
        if (assets.updateById(a) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(r, a, access);
    }

    /** 维修单列表。deptIds 非空时只看这些科室（科室一侧传数据范围内的科室）。统计按同样条件（不含状态）。 */
    public RepairPage page(PageQuery q, String status, Long deptId, String keyword, LocalDate from, LocalDate to, Collection<Long> deptIds) {
        List<Long> assetIds = null;
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            assetIds = assets.selectList(new LambdaQueryWrapper<Asset>().select(Asset::getId).and(x -> x.likeRight(Asset::getAssetNo, k)
                    .or().like(Asset::getName, k).or().likeRight(Asset::getSerialNo, k)).last("LIMIT 500")).stream().map(Asset::getId).toList();
        }
        final List<Long> ids = assetIds;
        java.util.function.Supplier<LambdaQueryWrapper<Repair>> base = () -> {
            LambdaQueryWrapper<Repair> w = new LambdaQueryWrapper<>();
            w.eq(deptId != null, Repair::getDeptId, deptId);
            if (deptIds != null) {
                if (deptIds.isEmpty()) w.apply("1 = 0");
                else w.in(Repair::getDeptId, deptIds);
            }
            if (ids != null) {
                String k = keyword.trim();
                if (ids.isEmpty()) w.likeRight(Repair::getRepairNo, k);
                else w.and(x -> x.in(Repair::getAssetId, ids).or().likeRight(Repair::getRepairNo, k));
            }
            w.ge(from != null, Repair::getReportedAt, from == null ? null : from.atStartOfDay());
            w.lt(to != null, Repair::getReportedAt, to == null ? null : to.plusDays(1).atStartOfDay());
            return w;
        };
        long reported = 0, repairing = 0, done = 0;
        BigDecimal cost = BigDecimal.ZERO;
        double hours = 0;
        for (Repair r : repairs.selectList(base.get().ne(Repair::getStatus, Repair.CANCELLED))) {
            switch (r.getStatus()) {
                case Repair.REPORTED -> reported++;
                case Repair.REPAIRING -> repairing++;
                default -> {
                    done++;
                    if (r.getCost() != null) cost = cost.add(r.getCost());
                    if (r.getFinishedAt() != null) hours += Duration.between(r.getReportedAt(), r.getFinishedAt()).toMinutes() / 60.0;
                }
            }
        }
        LambdaQueryWrapper<Repair> w = base.get();
        if (status != null && !status.isBlank()) w.in(Repair::getStatus, Arrays.asList(status.split(",")));
        w.orderByDesc(Repair::getReportedAt);
        var page = repairs.selectPage(q.toPage(), w);
        Map<Long, Asset> am = new HashMap<>();
        List<Long> aids = page.getRecords().stream().map(Repair::getAssetId).distinct().toList();
        if (!aids.isEmpty()) assets.selectByIds(aids).forEach(a -> am.put(a.getId(), a));
        return new RepairPage(PageResult.of(page, r -> toVO(r, am.get(r.getAssetId()), access)),
                new Stats(reported, repairing, done, cost, Math.round(hours * 10) / 10.0));
    }

    public RepairVO get(Long id, boolean deptSide) {
        Repair r = load(id);
        if (deptSide && !access.allowed(r.getDeptId())) throw new BizException(HttpStatus.FORBIDDEN, "asset.noAccess");
        return toVO(r, asset(r.getAssetId()), access);
    }
}

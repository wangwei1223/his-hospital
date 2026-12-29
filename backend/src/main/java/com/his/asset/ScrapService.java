package com.his.asset;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.asset.AssetEntities.Asset;
import com.his.asset.AssetEntities.Move;
import com.his.asset.AssetEntities.Repair;
import com.his.asset.AssetEntities.Scrap;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 设备报废：科室或设备科申请 → 财务审批。审批通过时先补提折旧到当月（当月报废当月照提），
 * 然后设备转为已报废、停止计提，记录报废时的原值、累计折旧和净值（净值即报废损失）。
 */
@Service
public class ScrapService {
    static final Set<String> DISPOSALS = Set.of("SELL", "DESTROY", "DONATE", "OTHER");
    private final AssetMappers.ScrapMapper scraps;
    private final AssetMappers.AssetMapper assets;
    private final AssetMappers.RepairMapper repairs;
    private final AssetService assetService;
    private final DepreciationService dep;
    private final AssetAccess access;
    private final SeqService seq;

    public ScrapService(AssetMappers.ScrapMapper scraps, AssetMappers.AssetMapper assets, AssetMappers.RepairMapper repairs, AssetService assetService,
                        DepreciationService dep, AssetAccess access, SeqService seq) {
        this.scraps = scraps; this.assets = assets; this.repairs = repairs; this.assetService = assetService; this.dep = dep; this.access = access;
        this.seq = seq;
    }

    public record ApplyForm(Long assetId, String reason, String disposalMode) {}
    public record ScrapVO(Long id, String scrapNo, Long assetId, String assetNo, String assetName, String model, Long deptId, String deptName,
                          String status, String reason, String disposalMode, String applicantName, LocalDateTime appliedAt,
                          BigDecimal originalValue, BigDecimal accDep, BigDecimal netValue, String reviewerName, LocalDateTime reviewedAt,
                          String reviewRemark, String cancelReason, LocalDate startDate, Integer lifeMonths, Integer depMonths) {}
    public record Stats(long submitted, long approved, BigDecimal approvedOriginal, BigDecimal approvedNet) {}
    public record ScrapPage(PageResult<ScrapVO> page, Stats stats) {}

    /** 未审批的单显示设备当前的原值 / 累计折旧 / 净值，审批后显示定案时的快照。 */
    static ScrapVO toVO(Scrap s, Asset a, AssetAccess access) {
        boolean snap = Scrap.APPROVED.equals(s.getStatus());
        BigDecimal ov = snap ? s.getOriginalValue() : a == null ? null : a.getOriginalValue();
        BigDecimal ad = snap ? s.getAccDep() : a == null ? null : a.getAccDep();
        BigDecimal nv = snap ? s.getNetValue() : a == null ? null : a.getOriginalValue().subtract(a.getAccDep());
        return new ScrapVO(s.getId(), s.getScrapNo(), s.getAssetId(), a == null ? null : a.getAssetNo(), a == null ? null : AssetService.label(a),
                a == null ? null : a.getModel(), s.getDeptId(), access.deptLabel(s.getDeptId()), s.getStatus(), s.getReason(), s.getDisposalMode(),
                s.getApplicantName(), s.getAppliedAt(), ov, ad, nv, s.getReviewerName(), s.getReviewedAt(), s.getReviewRemark(), s.getCancelReason(),
                a == null ? null : a.getStartDate(), a == null ? null : a.getLifeMonths(), a == null ? null : a.getDepMonths());
    }

    Scrap load(Long id) {
        Scrap s = id == null ? null : scraps.selectById(id);
        if (s == null) throw BizException.notFound("scrap");
        return s;
    }

    @Transactional
    public ScrapVO apply(ApplyForm f, boolean deptSide) {
        Asset a = assetService.load(f.assetId());
        if (Asset.SCRAPPED.equals(a.getStatus())) throw new BizException("asset.scrapped", a.getAssetNo());
        if (deptSide && (a.getUseDeptId() == null || !access.allowed(a.getUseDeptId())))
            throw new BizException(HttpStatus.FORBIDDEN, "asset.noAccess");
        if (a.getScrapPending() == 1) throw new BizException("asset.scrapOpen", a.getAssetNo());
        String reason = AssetAccess.trim(f.reason(), 500);
        if (reason == null) throw new BizException("asset.scrapReasonRequired");
        String mode = f.disposalMode() == null || f.disposalMode().isBlank() ? "OTHER" : f.disposalMode();
        if (!DISPOSALS.contains(mode)) throw new BizException("asset.disposalInvalid");
        Scrap s = new Scrap();
        s.setScrapNo(seq.next("EQP_SCRAP_NO"));
        s.setAssetId(a.getId());
        s.setDeptId(a.getUseDeptId() != null ? a.getUseDeptId() : access.manageDeptId());
        s.setStatus(Scrap.SUBMITTED);
        s.setReason(reason);
        s.setDisposalMode(mode);
        var u = CurrentUser.get();
        s.setApplicantId(u.userId());
        s.setApplicantName(u.displayName());
        s.setAppliedAt(LocalDateTime.now());
        scraps.insert(s);
        a.setScrapPending(1);
        assetService.save(a);
        return toVO(s, a, access);
    }

    /** 财务审批通过。审批人不能是申请人；设备有未完成的维修单时不能报废。 */
    @Transactional
    public ScrapVO approve(Long id, String remark) {
        Scrap s = load(id);
        if (!Scrap.SUBMITTED.equals(s.getStatus())) throw new BizException("asset.scrapBadStatus", s.getScrapNo());
        var u = CurrentUser.get();
        if (u.userId().equals(s.getApplicantId())) throw new BizException("asset.scrapSelfReview");
        Asset a = assetService.load(s.getAssetId());
        if (repairs.selectCount(new LambdaQueryWrapper<Repair>().eq(Repair::getAssetId, a.getId())
                .in(Repair::getStatus, Repair.REPORTED, Repair.REPAIRING)) > 0) throw new BizException("asset.scrapRepairOpen", a.getAssetNo());
        LocalDate today = LocalDate.now();
        a.setScrapDate(today);
        dep.catchUpForScrap(a);
        BigDecimal net = a.getOriginalValue().subtract(a.getAccDep());
        Long fromDept = a.getUseDeptId();
        String fromKeeper = a.getKeeper();
        a.setStatus(Asset.SCRAPPED);
        a.setScrapPending(0);
        a.setScrapNetValue(net);
        assetService.save(a);
        assetService.move(a, Move.SCRAP, fromDept, null, fromKeeper, null, today, s.getScrapNo());
        s.setStatus(Scrap.APPROVED);
        s.setOriginalValue(a.getOriginalValue());
        s.setAccDep(a.getAccDep());
        s.setNetValue(net);
        s.setReviewerId(u.userId());
        s.setReviewerName(u.displayName());
        s.setReviewedAt(LocalDateTime.now());
        s.setReviewRemark(AssetAccess.trim(remark, 200));
        if (scraps.updateById(s) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(s, a, access);
    }

    @Transactional
    public ScrapVO reject(Long id, String remark) {
        Scrap s = load(id);
        if (!Scrap.SUBMITTED.equals(s.getStatus())) throw new BizException("asset.scrapBadStatus", s.getScrapNo());
        String why = AssetAccess.trim(remark, 200);
        if (why == null) throw new BizException("asset.rejectReasonRequired");
        var u = CurrentUser.get();
        s.setStatus(Scrap.REJECTED);
        s.setReviewerId(u.userId());
        s.setReviewerName(u.displayName());
        s.setReviewedAt(LocalDateTime.now());
        s.setReviewRemark(why);
        if (scraps.updateById(s) != 1) throw new BizException("error.concurrentUpdate");
        return release(s);
    }

    /** 撤回申请：申请人本人，或设备科（非科室一侧）。 */
    @Transactional
    public ScrapVO cancel(Long id, String reason, boolean deptSide) {
        Scrap s = load(id);
        if (!Scrap.SUBMITTED.equals(s.getStatus())) throw new BizException("asset.scrapBadStatus", s.getScrapNo());
        String why = AssetAccess.trim(reason, 200);
        if (why == null) throw new BizException("asset.reasonRequired");
        if (deptSide && !CurrentUser.get().userId().equals(s.getApplicantId())) throw new BizException(HttpStatus.FORBIDDEN, "asset.scrapNotMine");
        s.setStatus(Scrap.CANCELLED);
        s.setCancelReason(why);
        if (scraps.updateById(s) != 1) throw new BizException("error.concurrentUpdate");
        return release(s);
    }

    private ScrapVO release(Scrap s) {
        Asset a = assetService.load(s.getAssetId());
        a.setScrapPending(0);
        assetService.save(a);
        return toVO(s, a, access);
    }

    public ScrapPage page(PageQuery q, String status, Long deptId, String keyword, LocalDate from, LocalDate to, Collection<Long> deptIds) {
        List<Long> assetIds = null;
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            assetIds = assets.selectList(new LambdaQueryWrapper<Asset>().select(Asset::getId).and(x -> x.likeRight(Asset::getAssetNo, k)
                    .or().like(Asset::getName, k).or().likeRight(Asset::getSerialNo, k)).last("LIMIT 500")).stream().map(Asset::getId).toList();
        }
        final List<Long> ids = assetIds;
        java.util.function.Supplier<LambdaQueryWrapper<Scrap>> base = () -> {
            LambdaQueryWrapper<Scrap> w = new LambdaQueryWrapper<>();
            w.eq(deptId != null, Scrap::getDeptId, deptId);
            if (deptIds != null) {
                if (deptIds.isEmpty()) w.apply("1 = 0");
                else w.in(Scrap::getDeptId, deptIds);
            }
            if (ids != null) {
                String k = keyword.trim();
                if (ids.isEmpty()) w.likeRight(Scrap::getScrapNo, k);
                else w.and(x -> x.in(Scrap::getAssetId, ids).or().likeRight(Scrap::getScrapNo, k));
            }
            w.ge(from != null, Scrap::getAppliedAt, from == null ? null : from.atStartOfDay());
            w.lt(to != null, Scrap::getAppliedAt, to == null ? null : to.plusDays(1).atStartOfDay());
            return w;
        };
        long submitted = 0, approved = 0;
        BigDecimal ov = BigDecimal.ZERO, nv = BigDecimal.ZERO;
        for (Scrap s : scraps.selectList(base.get().in(Scrap::getStatus, Scrap.SUBMITTED, Scrap.APPROVED))) {
            if (Scrap.SUBMITTED.equals(s.getStatus())) submitted++;
            else {
                approved++;
                if (s.getOriginalValue() != null) ov = ov.add(s.getOriginalValue());
                if (s.getNetValue() != null) nv = nv.add(s.getNetValue());
            }
        }
        LambdaQueryWrapper<Scrap> w = base.get();
        if (status != null && !status.isBlank()) w.in(Scrap::getStatus, Arrays.asList(status.split(",")));
        w.orderByDesc(Scrap::getAppliedAt);
        var page = scraps.selectPage(q.toPage(), w);
        Map<Long, Asset> am = new HashMap<>();
        List<Long> aids = page.getRecords().stream().map(Scrap::getAssetId).distinct().toList();
        if (!aids.isEmpty()) assets.selectByIds(aids).forEach(a -> am.put(a.getId(), a));
        return new ScrapPage(PageResult.of(page, s -> toVO(s, am.get(s.getAssetId()), access)), new Stats(submitted, approved, ov, nv));
    }

    public ScrapVO get(Long id, boolean deptSide) {
        Scrap s = load(id);
        if (deptSide && !access.allowed(s.getDeptId())) throw new BizException(HttpStatus.FORBIDDEN, "asset.noAccess");
        return toVO(s, assetService.load(s.getAssetId()), access);
    }
}

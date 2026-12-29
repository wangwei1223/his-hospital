package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.common.util.Pinyin;
import com.his.store.StoreEntities.Supplier;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** 供应商档案。许可证过期或停用的供应商不能提交 / 审核入库单。 */
@Service
public class SupplierService {
    static final Set<String> KINDS = Set.of(StoreEntities.DRUG, StoreEntities.MATERIAL, StoreEntities.BOTH);
    private final StoreMappers.SupplierMapper mapper;
    private final SeqService seq;
    private final ParamService params;

    public SupplierService(StoreMappers.SupplierMapper mapper, SeqService seq, ParamService params) {
        this.mapper = mapper; this.seq = seq; this.params = params;
    }

    public record Form(String code, String name, String kind, String creditCode, String licenseNo, LocalDate licenseExpiry,
                       String contact, String phone, String address, String remark) {}

    /** licenseState：OK / EXPIRING（临近到期）/ EXPIRED / NONE（未登记有效期）。 */
    public record SupplierVO(Long id, String code, String name, String kind, String creditCode, String licenseNo, LocalDate licenseExpiry,
                             String licenseState, String contact, String phone, String address, Integer status, String remark, Integer version) {}

    public PageResult<SupplierVO> page(PageQuery q, String keyword, String kind, Integer status) {
        var w = new LambdaQueryWrapper<Supplier>()
                .eq(status != null, Supplier::getStatus, status)
                .and(kind != null && !kind.isBlank(), x -> x.eq(Supplier::getKind, kind).or().eq(Supplier::getKind, StoreEntities.BOTH))
                .orderByAsc(Supplier::getCode);
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            w.and(x -> x.likeRight(Supplier::getCode, k).or().like(Supplier::getName, k).or().like(Supplier::getPinyin, k.toUpperCase()));
        }
        return PageResult.of(mapper.selectPage(q.toPage(), w), this::toVO);
    }

    /** 下拉：启用的、可供该类物品的供应商（含许可证状态，前端提示）。 */
    public List<SupplierVO> options(String kind, String keyword) {
        var w = new LambdaQueryWrapper<Supplier>().eq(Supplier::getStatus, 1)
                .and(kind != null && !kind.isBlank(), x -> x.eq(Supplier::getKind, kind).or().eq(Supplier::getKind, StoreEntities.BOTH))
                .orderByAsc(Supplier::getCode).last("LIMIT 50");
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            w.and(x -> x.likeRight(Supplier::getCode, k).or().like(Supplier::getName, k).or().like(Supplier::getPinyin, k.toUpperCase()));
        }
        return mapper.selectList(w).stream().map(this::toVO).toList();
    }

    /** 启用的、可供该类物品的供应商中许可证临近到期或已过期（或未登记有效期）的，预警用。 */
    public List<SupplierVO> licenseAlerts(String kind) {
        var w = new LambdaQueryWrapper<Supplier>().eq(Supplier::getStatus, 1)
                .and(kind != null && !kind.isBlank(), x -> x.eq(Supplier::getKind, kind).or().eq(Supplier::getKind, StoreEntities.BOTH))
                .orderByAsc(Supplier::getLicenseExpiry).orderByAsc(Supplier::getCode);
        return mapper.selectList(w).stream().map(this::toVO).filter(v -> !"OK".equals(v.licenseState())).toList();
    }

    public Supplier get(Long id) {
        Supplier s = id == null ? null : mapper.selectById(id);
        if (s == null) throw BizException.notFound("supplier");
        return s;
    }

    @Transactional
    public SupplierVO save(Long id, Form f) {
        String name = trim(f.name(), 100);
        if (name == null) throw new BizException("store.supplierNameRequired");
        if (f.kind() == null || !KINDS.contains(f.kind())) throw new BizException("error.validation", "kind");
        String credit = trim(f.creditCode(), 30);
        if (credit != null && !credit.matches("[0-9A-Z]{18}")) throw new BizException("store.creditCodeInvalid");
        Supplier s = id == null ? new Supplier() : get(id);
        String code = trim(f.code(), 20);
        if (id == null) {
            if (code == null) code = seq.next("SUPPLIER_CODE");
            s.setStatus(1);
        } else if (code == null) code = s.getCode();
        if (!code.equals(s.getCode()) && mapper.selectCount(new LambdaQueryWrapper<Supplier>().eq(Supplier::getCode, code)) > 0)
            throw new BizException("store.supplierCodeExists", code);
        if (credit != null && mapper.selectCount(new LambdaQueryWrapper<Supplier>().eq(Supplier::getCreditCode, credit)
                .ne(id != null, Supplier::getId, id)) > 0) throw new BizException("store.creditCodeExists", credit);
        s.setCode(code);
        s.setName(name);
        s.setPinyin(Pinyin.initials(name));
        s.setKind(f.kind());
        s.setCreditCode(credit);
        s.setLicenseNo(trim(f.licenseNo(), 50));
        s.setLicenseExpiry(f.licenseExpiry());
        s.setContact(trim(f.contact(), 50));
        s.setPhone(trim(f.phone(), 30));
        s.setAddress(trim(f.address(), 200));
        s.setRemark(trim(f.remark(), 200));
        if (id == null) mapper.insert(s);
        else if (mapper.updateById(s) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(mapper.selectById(s.getId()));
    }

    @Transactional
    public SupplierVO setStatus(Long id, int status) {
        Supplier s = get(id);
        s.setStatus(status == 1 ? 1 : 0);
        if (mapper.updateById(s) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(mapper.selectById(id));
    }

    /** 提交 / 审核入库前校验：启用、可供该类物品、许可证未过期（未登记有效期的视为不合格）。 */
    public Supplier requireUsable(Long id, String itemKind) {
        if (id == null) throw new BizException("store.supplierRequired");
        Supplier s = get(id);
        if (!Integer.valueOf(1).equals(s.getStatus())) throw new BizException("store.supplierDisabled", s.getName());
        if (!StoreEntities.BOTH.equals(s.getKind()) && !s.getKind().equals(itemKind)) throw new BizException("store.supplierKindMismatch", s.getName());
        if (s.getLicenseExpiry() == null) throw new BizException("store.supplierNoLicense", s.getName());
        if (s.getLicenseExpiry().isBefore(LocalDate.now())) throw new BizException("store.supplierLicenseExpired", s.getName(), s.getLicenseExpiry().toString());
        return s;
    }

    String licenseState(LocalDate expiry) {
        if (expiry == null) return "NONE";
        LocalDate today = LocalDate.now();
        if (expiry.isBefore(today)) return "EXPIRED";
        return expiry.isBefore(today.plusDays(params.getInt("sto.licenseWarnDays", 30))) ? "EXPIRING" : "OK";
    }

    SupplierVO toVO(Supplier s) {
        return new SupplierVO(s.getId(), s.getCode(), s.getName(), s.getKind(), s.getCreditCode(), s.getLicenseNo(), s.getLicenseExpiry(),
                licenseState(s.getLicenseExpiry()), s.getContact(), s.getPhone(), s.getAddress(), s.getStatus(), s.getRemark(), s.getVersion());
    }

    static String trim(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}

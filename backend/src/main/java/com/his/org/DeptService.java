package com.his.org;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.common.util.Pinyin;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

@Service
public class DeptService {
    static final Set<String> CATEGORIES = Set.of("CLINICAL", "MEDTECH", "ADMIN", "LOGISTICS");
    static final Set<String> UNIT_TYPES = Set.of("DEPT", "WARD", "PHARMACY", "WAREHOUSE", "CASHIER", "EXEC");
    private final OrgMappers.DeptMapper mapper;
    private final SeqService seq;

    public DeptService(OrgMappers.DeptMapper mapper, SeqService seq) {
        this.mapper = mapper;
        this.seq = seq;
    }

    public List<Dept> list(String unitType, boolean activeOnly) {
        return mapper.selectList(new LambdaQueryWrapper<Dept>()
                .eq(unitType != null && !unitType.isBlank(), Dept::getUnitType, unitType)
                .eq(activeOnly, Dept::getStatus, 1)
                .orderByAsc(Dept::getSortNo, Dept::getCode));
    }

    public Dept get(Long id) {
        Dept d = mapper.selectById(id);
        if (d == null) throw BizException.notFound("dept");
        return d;
    }

    public Dept findByCode(String code) {
        return code == null ? null : mapper.selectOne(new LambdaQueryWrapper<Dept>().eq(Dept::getCode, code.trim()));
    }

    /** 按编码或名称找单元（名称须唯一），用于导入等按文字引用科室的场景。 */
    public Dept resolve(String codeOrName) {
        if (codeOrName == null || codeOrName.isBlank()) return null;
        Dept d = findByCode(codeOrName);
        if (d != null) return d;
        List<Dept> byName = mapper.selectList(new LambdaQueryWrapper<Dept>().eq(Dept::getName, codeOrName.trim()));
        if (byName.size() > 1) throw new BizException("dept.nameAmbiguous", codeOrName);
        if (byName.isEmpty()) throw new BizException("dept.codeOrNameNotFound", codeOrName);
        return byName.getFirst();
    }

    @Transactional
    public Dept save(Long id, Dept form) {
        if (!CATEGORIES.contains(form.getDeptCategory())) throw new BizException("error.validation", "deptCategory");
        if (!UNIT_TYPES.contains(form.getUnitType())) throw new BizException("error.validation", "unitType");
        if (id != null && id.equals(form.getParentId())) throw new BizException("dept.parentSelf");
        Dept d = id == null ? new Dept() : get(id);
        if (id == null) {
            String code = form.getCode() == null || form.getCode().isBlank() ? seq.next(SeqService.DEPT_CODE) : form.getCode().trim();
            if (mapper.exists(new LambdaQueryWrapper<Dept>().eq(Dept::getCode, code))) throw new BizException("dept.codeTaken", code);
            d.setCode(code);
            d.setStatus(1);
        }
        d.setName(form.getName().trim());
        d.setNameEn(form.getNameEn());
        d.setPinyin(Pinyin.initials(d.getName()));
        d.setDeptCategory(form.getDeptCategory());
        d.setUnitType(form.getUnitType());
        d.setParentId(form.getParentId());
        d.setOutpatient(form.getOutpatient() == null ? 0 : form.getOutpatient());
        d.setInpatient(form.getInpatient() == null ? 0 : form.getInpatient());
        d.setLocation(form.getLocation());
        d.setPhone(form.getPhone());
        d.setSortNo(form.getSortNo() == null ? 0 : form.getSortNo());
        d.setDirectorId(form.getDirectorId());
        if (id == null) mapper.insert(d); else mapper.updateById(d);
        return d;
    }

    /** 未设置科室主任时设置（演示数据初始化用）。 */
    @Transactional
    public void setDirectorIfAbsent(Long id, Long staffId) {
        Dept d = mapper.selectById(id);
        if (d == null || d.getDirectorId() != null) return;
        d.setDirectorId(staffId);
        mapper.updateById(d);
    }

    @Transactional
    public void setStatus(Long id, int status) {
        Dept d = get(id);
        d.setStatus(status);
        mapper.updateById(d);
    }
}

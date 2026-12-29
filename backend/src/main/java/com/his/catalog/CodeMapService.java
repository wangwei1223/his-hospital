package com.his.catalog;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.CatalogServices.*;
import com.his.common.exception.BizException;
import com.his.dict.DictService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 编码映射（PLT-06）：院内码 ↔ 外部编码（编码体系 + 版本 + 编码联合识别）。
 * 映射作废不删除；同一院内码在同一编码体系下只有一个默认映射。
 */
@Service
public class CodeMapService {
    static final Set<String> RELATIONS = Set.of("EQUIVALENT", "BROADER", "NARROWER", "NAME_CHANGED");
    private final CatalogMappers.CodeMapMapper mapper;
    private final DictService dict;
    private final Map<String, CatalogService<?>> owners;

    public CodeMapService(CatalogMappers.CodeMapMapper mapper, DictService dict, DiagnosisService diagnoses,
                          ProcedureService procedures, ClinicalItemService items, ChargeItemService charges,
                          DrugService drugs, MaterialService materials) {
        this.mapper = mapper; this.dict = dict;
        this.owners = Map.of("DIAGNOSIS", diagnoses, "PROCEDURE", procedures, "ITEM", items, "CHARGE", charges,
                "DRUG", drugs, "MATERIAL", materials);
    }

    public List<CodeMap> list(String entityType, String internalCode) {
        return mapper.selectList(new LambdaQueryWrapper<CodeMap>().eq(CodeMap::getEntityType, entityType)
                .eq(CodeMap::getInternalCode, internalCode)
                .orderByAsc(CodeMap::getCodeSystem).orderByDesc(CodeMap::getIsDefault).orderByDesc(CodeMap::getCodeVersion));
    }

    /** 外部编码反查院内码（如按 ICD-10 编码找院内诊断）。 */
    public List<CodeMap> findByExternal(String entityType, String codeSystem, String externalCode) {
        return mapper.selectList(new LambdaQueryWrapper<CodeMap>().eq(CodeMap::getEntityType, entityType)
                .eq(CodeMap::getCodeSystem, codeSystem).eq(CodeMap::getExternalCode, externalCode).eq(CodeMap::getStatus, 1));
    }

    /** 某院内码在指定编码体系下、指定日期有效的默认映射。 */
    public CodeMap defaultMapping(String entityType, String internalCode, String codeSystem, LocalDate on) {
        return mapper.selectOne(new LambdaQueryWrapper<CodeMap>().eq(CodeMap::getEntityType, entityType)
                .eq(CodeMap::getInternalCode, internalCode).eq(CodeMap::getCodeSystem, codeSystem)
                .eq(CodeMap::getStatus, 1).eq(CodeMap::getIsDefault, 1)
                .and(w -> w.isNull(CodeMap::getEffectiveFrom).or().le(CodeMap::getEffectiveFrom, on))
                .and(w -> w.isNull(CodeMap::getEffectiveTo).or().gt(CodeMap::getEffectiveTo, on))
                .last("LIMIT 1"));
    }

    /** 某编码体系下当前有效的全部默认映射（医保目录同步等）。 */
    public List<CodeMap> activeDefaults(String entityType, String codeSystem) {
        LocalDate today = LocalDate.now();
        return mapper.selectList(new LambdaQueryWrapper<CodeMap>().eq(CodeMap::getEntityType, entityType)
                .eq(CodeMap::getCodeSystem, codeSystem).eq(CodeMap::getStatus, 1).eq(CodeMap::getIsDefault, 1)
                .and(w -> w.isNull(CodeMap::getEffectiveFrom).or().le(CodeMap::getEffectiveFrom, today))
                .and(w -> w.isNull(CodeMap::getEffectiveTo).or().gt(CodeMap::getEffectiveTo, today)));
    }

    /** 批量取默认映射：按编码体系优先级取第一个当前有效的默认映射。 */
    public Map<String, CodeMap> defaults(String entityType, java.util.Collection<String> codes, List<String> preferredSystems) {
        if (codes.isEmpty()) return Map.of();
        LocalDate today = LocalDate.now();
        Map<String, CodeMap> out = new java.util.HashMap<>();
        mapper.selectList(new LambdaQueryWrapper<CodeMap>().eq(CodeMap::getEntityType, entityType)
                        .in(CodeMap::getInternalCode, codes).eq(CodeMap::getStatus, 1).eq(CodeMap::getIsDefault, 1)
                        .and(w -> w.isNull(CodeMap::getEffectiveFrom).or().le(CodeMap::getEffectiveFrom, today))
                        .and(w -> w.isNull(CodeMap::getEffectiveTo).or().gt(CodeMap::getEffectiveTo, today)))
                .stream()
                .sorted(java.util.Comparator.comparingInt(m -> {
                    int i = preferredSystems.indexOf(m.getCodeSystem());
                    return i < 0 ? Integer.MAX_VALUE : i;
                }))
                .forEach(m -> out.putIfAbsent(m.getInternalCode(), m));
        return out;
    }

    /** 院内码 → 标准编码（诊断取 ICD-10、手术操作取 ICD-9-CM-3 的当前默认映射），供其他模块展示用。entityType：DIAGNOSIS / PROCEDURE。 */
    public Map<String, String> standardCodes(String entityType, java.util.Collection<String> codes) {
        List<String> systems = "PROCEDURE".equals(entityType) ? CatalogControllers.PROC_SYSTEMS : CatalogControllers.DIAG_SYSTEMS;
        Map<String, String> out = new java.util.HashMap<>();
        defaults(entityType, codes, systems).forEach((k, v) -> out.put(k, v.getExternalCode()));
        return out;
    }

    @Transactional
    public CodeMap save(Long id, CodeMap f) {
        CodeMap m;
        if (id == null) {
            CatalogService<?> owner = owners.get(f.getEntityType());
            if (owner == null && !"ROUTE".equals(f.getEntityType())) throw new BizException("error.validation", "entityType");
            if (owner != null) owner.requireByCode(f.getInternalCode());
            else if (!dict.exists("ROUTE", f.getInternalCode())) throw new BizException("catalog.codeNotFound", f.getInternalCode());
            m = new CodeMap();
            m.setEntityType(f.getEntityType());
            m.setInternalCode(f.getInternalCode());
            m.setStatus(1);
        } else {
            m = get(id);
        }
        if (f.getCodeSystem() == null || !dict.exists("CODE_SYSTEM", f.getCodeSystem())) throw new BizException("error.validation", "codeSystem");
        if (f.getCodeVersion() == null || f.getCodeVersion().isBlank()) throw new BizException("error.validation", "codeVersion");
        if (f.getExternalCode() == null || f.getExternalCode().isBlank()) throw new BizException("error.validation", "externalCode");
        String relation = f.getRelation() == null ? "EQUIVALENT" : f.getRelation();
        if (!RELATIONS.contains(relation)) throw new BizException("error.validation", "relation");
        if (f.getEffectiveFrom() != null && f.getEffectiveTo() != null && !f.getEffectiveTo().isAfter(f.getEffectiveFrom()))
            throw new BizException("price.invalidPeriod");
        m.setCodeSystem(f.getCodeSystem());
        m.setCodeVersion(f.getCodeVersion().trim());
        m.setExternalCode(f.getExternalCode().trim());
        m.setExternalName(f.getExternalName());
        m.setRelation(relation);
        m.setNeedsReview(f.getNeedsReview() != null && f.getNeedsReview() == 1 ? 1 : 0);
        m.setIsDefault(f.getIsDefault() != null && f.getIsDefault() == 1 ? 1 : 0);
        m.setEffectiveFrom(f.getEffectiveFrom());
        m.setEffectiveTo(f.getEffectiveTo());
        m.setRemark(f.getRemark());
        boolean dup = mapper.exists(new LambdaQueryWrapper<CodeMap>().eq(CodeMap::getEntityType, m.getEntityType())
                .eq(CodeMap::getInternalCode, m.getInternalCode()).eq(CodeMap::getCodeSystem, m.getCodeSystem())
                .eq(CodeMap::getCodeVersion, m.getCodeVersion()).eq(CodeMap::getExternalCode, m.getExternalCode())
                .ne(id != null, CodeMap::getId, id));
        if (dup) throw new BizException("catalog.mappingExists");
        if (m.getIsDefault() == 1) clearDefault(m, id);
        if (id == null) mapper.insert(m); else mapper.updateById(m);
        return m;
    }

    private void clearDefault(CodeMap m, Long exceptId) {
        for (CodeMap o : mapper.selectList(new LambdaQueryWrapper<CodeMap>().eq(CodeMap::getEntityType, m.getEntityType())
                .eq(CodeMap::getInternalCode, m.getInternalCode()).eq(CodeMap::getCodeSystem, m.getCodeSystem())
                .eq(CodeMap::getIsDefault, 1).ne(exceptId != null, CodeMap::getId, exceptId))) {
            o.setIsDefault(0);
            mapper.updateById(o);
        }
    }

    public CodeMap get(Long id) {
        CodeMap m = mapper.selectById(id);
        if (m == null) throw BizException.notFound("mapping");
        return m;
    }

    @Transactional
    public void setStatus(Long id, int status) {
        CodeMap m = get(id);
        m.setStatus(status == 1 ? 1 : 0);
        if (m.getStatus() == 0) m.setIsDefault(0);
        mapper.updateById(m);
    }
}

package com.his.clinical;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.clinical.ClinicalEntities.InteractionRule;
import com.his.common.exception.BizException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

/** 配伍禁忌规则库维护（RUL-04）。规则按成分或药理分类匹配，与药品目录的"主要成分""药理分类"一致。 */
@Service
public class InteractionService {
    static final Set<String> KINDS = Set.of("INGREDIENT", "CLASS");
    static final Set<String> SEVERITIES = Set.of("FORBID", "CAUTION");
    private final ClinicalEntities.InteractionMapper mapper;

    public InteractionService(ClinicalEntities.InteractionMapper mapper) { this.mapper = mapper; }

    public record InteractionForm(String firstKind, String firstValue, String secondKind, String secondValue, String severity,
                                  String description, String descriptionEn) {}

    public List<InteractionRule> list(String keyword, Integer status) {
        String k = keyword == null ? null : keyword.trim();
        return mapper.selectList(new LambdaQueryWrapper<InteractionRule>()
                .eq(status != null, InteractionRule::getStatus, status)
                .and(k != null && !k.isEmpty(), w -> w.like(InteractionRule::getFirstValue, k).or().like(InteractionRule::getSecondValue, k)
                        .or().like(InteractionRule::getDescription, k))
                .orderByAsc(InteractionRule::getId));
    }

    public InteractionRule save(Long id, InteractionForm f) {
        if (!KINDS.contains(f.firstKind()) || !KINDS.contains(f.secondKind())) throw new BizException("error.validation", "kind");
        if (!SEVERITIES.contains(f.severity())) throw new BizException("error.validation", "severity");
        if (blank(f.firstValue()) || blank(f.secondValue()) || blank(f.description())) throw new BizException("error.validation", "value");
        String a = f.firstValue().trim(), b = f.secondValue().trim();
        if (a.equals(b) && f.firstKind().equals(f.secondKind())) throw new BizException("error.validation", "value");
        boolean dup = mapper.exists(new LambdaQueryWrapper<InteractionRule>().ne(id != null, InteractionRule::getId, id)
                .and(w -> w.nested(x -> x.eq(InteractionRule::getFirstKind, f.firstKind()).eq(InteractionRule::getFirstValue, a)
                                .eq(InteractionRule::getSecondKind, f.secondKind()).eq(InteractionRule::getSecondValue, b))
                        .or(x -> x.eq(InteractionRule::getFirstKind, f.secondKind()).eq(InteractionRule::getFirstValue, b)
                                .eq(InteractionRule::getSecondKind, f.firstKind()).eq(InteractionRule::getSecondValue, a))));
        if (dup) throw new BizException("error.duplicate");
        InteractionRule r = id == null ? new InteractionRule() : get(id);
        r.setFirstKind(f.firstKind());
        r.setFirstValue(a);
        r.setSecondKind(f.secondKind());
        r.setSecondValue(b);
        r.setSeverity(f.severity());
        r.setDescription(f.description().trim());
        r.setDescriptionEn(blank(f.descriptionEn()) ? null : f.descriptionEn().trim());
        if (id == null) { r.setStatus(1); mapper.insert(r); }
        else if (mapper.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return get(r.getId());
    }

    public void setStatus(Long id, int status) {
        InteractionRule r = get(id);
        r.setStatus(status == 1 ? 1 : 0);
        if (mapper.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
    }

    private InteractionRule get(Long id) {
        InteractionRule r = mapper.selectById(id);
        if (r == null) throw BizException.notFound("interaction");
        return r;
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}

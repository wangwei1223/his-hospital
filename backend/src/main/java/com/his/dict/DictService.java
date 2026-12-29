package com.his.dict;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.common.util.Pinyin;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class DictService {
    private final DictMappers.DictTypeMapper types;
    private final DictMappers.DictItemMapper items;

    public DictService(DictMappers.DictTypeMapper types, DictMappers.DictItemMapper items) {
        this.types = types;
        this.items = items;
    }

    public List<DictType> types() {
        return types.selectList(new LambdaQueryWrapper<DictType>().orderByAsc(DictType::getSortNo));
    }

    public List<DictItem> items(String type, boolean activeOnly) {
        return items.selectList(new LambdaQueryWrapper<DictItem>().eq(DictItem::getTypeCode, type)
                .eq(activeOnly, DictItem::getStatus, 1).orderByAsc(DictItem::getSortNo, DictItem::getItemCode));
    }

    /** 值域中是否存在启用的代码（其他模块校验输入用）。 */
    public boolean exists(String type, String code) {
        return items.exists(new LambdaQueryWrapper<DictItem>().eq(DictItem::getTypeCode, type)
                .eq(DictItem::getItemCode, code).eq(DictItem::getStatus, 1));
    }

    /** 批量取多个值域（前端下拉框一次加载）。 */
    public Map<String, List<DictItem>> batch(Collection<String> typeCodes) {
        if (typeCodes.isEmpty()) return Map.of();
        Map<String, List<DictItem>> m = items.selectList(new LambdaQueryWrapper<DictItem>()
                        .in(DictItem::getTypeCode, typeCodes).eq(DictItem::getStatus, 1)
                        .orderByAsc(DictItem::getSortNo, DictItem::getItemCode))
                .stream().collect(Collectors.groupingBy(DictItem::getTypeCode, LinkedHashMap::new, Collectors.toList()));
        typeCodes.forEach(t -> m.putIfAbsent(t, List.of()));
        return m;
    }

    private DictType type(String code) {
        DictType t = types.selectById(code);
        if (t == null) throw BizException.notFound("dict type");
        return t;
    }

    @Transactional
    public DictItem create(String typeCode, DictItem f) {
        DictType t = type(typeCode);
        if (t.getEditable() == 0) throw new BizException("dict.standardReadonly", t.getName());
        if (items.exists(new LambdaQueryWrapper<DictItem>().eq(DictItem::getTypeCode, typeCode)
                .eq(DictItem::getItemCode, f.getItemCode()))) throw new BizException("dict.codeTaken", f.getItemCode());
        DictItem i = new DictItem();
        i.setTypeCode(typeCode);
        i.setItemCode(f.getItemCode().trim());
        i.setName(f.getName().trim());
        i.setNameEn(f.getNameEn());
        i.setPinyin(Pinyin.initials(i.getName()));
        i.setSortNo(f.getSortNo() == null ? 0 : f.getSortNo());
        i.setStatus(1);
        items.insert(i);
        return i;
    }

    @Transactional
    public void update(Long id, DictItem f) {
        DictItem i = items.selectById(id);
        if (i == null) throw BizException.notFound("dict item");
        boolean standard = type(i.getTypeCode()).getEditable() == 0;
        if (!standard) {
            i.setName(f.getName().trim());
            i.setPinyin(Pinyin.initials(i.getName()));
            if (f.getStatus() != null) i.setStatus(f.getStatus());
        }
        i.setNameEn(f.getNameEn());
        if (f.getSortNo() != null) i.setSortNo(f.getSortNo());
        items.updateById(i);
    }
}

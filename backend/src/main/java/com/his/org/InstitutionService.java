package com.his.org;

import org.springframework.stereotype.Service;

/** 本院信息（病案首页、打印抬头等使用）。 */
@Service
public class InstitutionService {
    private final OrgMappers.InstitutionMapper mapper;
    public InstitutionService(OrgMappers.InstitutionMapper mapper) { this.mapper = mapper; }

    public Institution get() { return mapper.selectById(1L); }

    /** 应急服务器：用主系统同步来的本院信息覆盖本地（打印抬头一致）。先读后改。 */
    public void copyFrom(Institution src) {
        if (src == null || src.getName() == null) return;
        Institution x = get();
        if (x == null) return;
        x.setCode(src.getCode()); x.setName(src.getName()); x.setNameEn(src.getNameEn()); x.setShortName(src.getShortName()); x.setGrade(src.getGrade());
        x.setHospType(src.getHospType()); x.setOwnership(src.getOwnership()); x.setAddress(src.getAddress()); x.setPhone(src.getPhone());
        mapper.updateById(x);
    }
}

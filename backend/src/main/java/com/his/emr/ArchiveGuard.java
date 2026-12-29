package com.his.emr;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.emr.CaseEntities.CaseMapper;
import com.his.emr.CaseEntities.EmrCase;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 病案归档后只读（EMR-10）：病历文书、病案首页、终末质控的写操作先检查。 */
@Component
public class ArchiveGuard {
    public static final String ARCHIVED = "ARCHIVED";
    private final CaseMapper cases;

    public ArchiveGuard(CaseMapper cases) { this.cases = cases; }

    public boolean archived(Long admissionId) {
        if (admissionId == null) return false;
        return cases.selectCount(new LambdaQueryWrapper<EmrCase>().eq(EmrCase::getAdmissionId, admissionId)
                .eq(EmrCase::getStatus, ARCHIVED)) > 0;
    }

    public void check(Long admissionId) {
        if (archived(admissionId)) throw new BizException(HttpStatus.CONFLICT, "emr.archived");
    }
}

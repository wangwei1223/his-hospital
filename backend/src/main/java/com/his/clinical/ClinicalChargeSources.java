package com.his.clinical;

import com.his.billing.ChargeService;
import com.his.billing.ChargeSourceDescriber;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** 收费处显示的开单信息：处方（西药 / 中药 + 处方号）、申请单（检验 / 检查 / 治疗 + 申请号）。 */
public final class ClinicalChargeSources {
    private ClinicalChargeSources() {}

    @Component
    public static class Prescriptions implements ChargeSourceDescriber {
        private final ClinicalEntities.PrescriptionMapper mapper;
        public Prescriptions(ClinicalEntities.PrescriptionMapper mapper) { this.mapper = mapper; }
        @Override public String sourceType() { return ChargeService.SOURCE_RX; }
        @Override
        public Map<Long, SourceInfo> describe(Collection<Long> ids) {
            Map<Long, SourceInfo> m = new HashMap<>();
            if (ids.isEmpty()) return m;
            mapper.selectByIds(ids).forEach(r -> m.put(r.getId(), new SourceInfo(r.getRxKind(), r.getRxNo(), r.getDoctorName())));
            return m;
        }
    }

    @Component
    public static class Requests implements ChargeSourceDescriber {
        private final ClinicalEntities.RequestMapper mapper;
        public Requests(ClinicalEntities.RequestMapper mapper) { this.mapper = mapper; }
        @Override public String sourceType() { return ChargeService.SOURCE_REQ; }
        @Override
        public Map<Long, SourceInfo> describe(Collection<Long> ids) {
            Map<Long, SourceInfo> m = new HashMap<>();
            if (ids.isEmpty()) return m;
            mapper.selectByIds(ids).forEach(r -> m.put(r.getId(), new SourceInfo(r.getRequestType(), r.getReqNo(), r.getDoctorName())));
            return m;
        }
    }
}

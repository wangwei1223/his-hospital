package com.his.opd;

import com.his.billing.SettlementService;
import com.his.billing.VisitBillingProvider;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import org.springframework.stereotype.Component;

/** 给收费模块提供就诊信息：就诊号、科室、医生，医保就诊的 2201 挂号信息（门诊收费沿用）。 */
@Component
public class OpdVisitBillingProvider implements VisitBillingProvider {
    private final OpdMappers.VisitMapper visits;
    private final RegistrationService registrations;
    private final DoctorVisitService doctorVisits;
    private final SmCrypto crypto;

    public OpdVisitBillingProvider(OpdMappers.VisitMapper visits, RegistrationService registrations, DoctorVisitService doctorVisits, SmCrypto crypto) {
        this.visits = visits; this.registrations = registrations; this.doctorVisits = doctorVisits; this.crypto = crypto;
    }

    @Override
    public VisitInfo info(Long visitId) {
        Visit v = visits.selectById(visitId);
        if (v == null) throw BizException.notFound("visit");
        RegistrationService.VisitVO vo = registrations.view(visitId);
        SettlementService.InsContext ins = v.getInsMdtrtId() == null ? null : new SettlementService.InsContext(v.getInsPsnNo(), v.getInsInsutype(),
                v.getInsMdtrtId(), v.getInsCertType(), v.getInsCertNoEnc() == null ? null : crypto.decrypt(v.getInsCertNoEnc()));
        return new VisitInfo(v.getId(), v.getPatientId(), v.getVisitNo(), v.getVisitDate(), v.getDeptId(), vo.deptName(), vo.deptNameEn(),
                v.getDoctorId(), vo.doctorName(), vo.doctorNameEn(), ins == null ? "SELF" : "INSURANCE", ins);
    }

    @Override
    public void checkPointOfCare(Long visitId) { doctorVisits.requireViewable(visitId); }
}

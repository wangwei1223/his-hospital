package com.his.emr;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.crypto.SmCrypto;
import com.his.emr.EmrEntities.*;
import com.his.patient.PatientMergeListener;
import org.springframework.stereotype.Component;

/**
 * 患者档案合并：病历随患者迁移。单独成类（只依赖本模块的表），避免与 PatientService 循环依赖。
 * 校验码包含患者 ID，迁移后按新患者 ID 重算；原本已不一致（被篡改）的保持不一致，不借合并洗白。
 */
@Component
public class EmrMergeListener implements PatientMergeListener {
    private final DocumentMapper docs;
    private final VersionMapper versions;
    private final UnlockMapper unlocks;
    private final SmCrypto crypto;

    private final com.his.integrity.SealService seals;

    public EmrMergeListener(DocumentMapper docs, VersionMapper versions, UnlockMapper unlocks, SmCrypto crypto,
                            com.his.integrity.SealService seals) {
        this.seals = seals;
        this.docs = docs; this.versions = versions; this.unlocks = unlocks; this.crypto = crypto;
    }

    @Override
    public void onMerge(Long keepPatientId, Long mergedPatientId) {
        java.util.List<EmrDocument> list = docs.selectList(new LambdaQueryWrapper<EmrDocument>().eq(EmrDocument::getPatientId, mergedPatientId));
        // 封签同样只对合并前有效的重新封签
        java.util.List<Long> intact = list.isEmpty() ? java.util.List.of()
                : seals.intactBefore(com.his.integrity.SealService.EMR_DOC, list.stream().map(EmrDocument::getId).toList());
        for (EmrDocument d : list) {
            d.setContentHash(rehash(d.getId(), d.getVersionNo(), d.getContent(), d.getContentHash(), mergedPatientId, keepPatientId));
            d.setPatientId(keepPatientId);
            docs.updateById(d);
            for (EmrDocumentVersion v : versions.selectList(new LambdaQueryWrapper<EmrDocumentVersion>().eq(EmrDocumentVersion::getDocumentId, d.getId()))) {
                v.setContentHash(rehash(d.getId(), v.getVersionNo(), v.getContent(), v.getContentHash(), mergedPatientId, keepPatientId));
                versions.updateById(v);
            }
        }
        seals.resealAll(com.his.integrity.SealService.EMR_DOC, intact);
        for (EmrUnlockRequest r : unlocks.selectList(new LambdaQueryWrapper<EmrUnlockRequest>().eq(EmrUnlockRequest::getPatientId, mergedPatientId))) {
            r.setPatientId(keepPatientId);
            unlocks.updateById(r);
        }
    }

    private String rehash(Long id, int no, String content, String old, Long from, Long to) {
        boolean ok = EmrService.hash(crypto, id, no, from, content).equals(old);
        return ok ? EmrService.hash(crypto, id, no, to, content) : "TAMPERED";
    }
}

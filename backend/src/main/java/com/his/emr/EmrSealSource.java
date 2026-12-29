package com.his.emr;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.crypto.SmCrypto;
import com.his.emr.EmrEntities.DocumentMapper;
import com.his.emr.EmrEntities.EmrDocument;
import com.his.integrity.SealService;
import com.his.integrity.SealSource;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 病历文书封签：提交（无需审签）或审签完成时封签，退回修改时撤封。
 * 纳入：患者、就诊、文书类型、标题、版本号、按正文重算的校验码、书写人、提交人与时间、审签人与时间、记录时间。
 */
@Component
public class EmrSealSource implements SealSource {
    private final DocumentMapper docs;
    private final SmCrypto crypto;

    public EmrSealSource(DocumentMapper docs, SmCrypto crypto) { this.docs = docs; this.crypto = crypto; }

    @Override public String bizType() { return SealService.EMR_DOC; }

    @Override public String members(long id) { return ""; }

    @Override
    public String canonical(long id, String members) {
        EmrDocument d = docs.selectById(id);
        if (d == null) return null;
        StringBuilder sb = new StringBuilder();
        // 正文按当前内容重算（而不是取已存的校验码），只改正文或连校验码一起改都能发现
        String contentMac = EmrService.hash(crypto, d.getId(), d.getVersionNo() == null ? 0 : d.getVersionNo(), d.getPatientId(), d.getContent());
        for (Object v : new Object[]{d.getId(), d.getPatientId(), d.getVisitId(), d.getAdmissionId(), d.getDocType(), d.getTitle(),
                d.getVersionNo(), contentMac, d.getAuthorId(), d.getAuthorTitle(), d.getSubmittedBy(), d.getSubmittedAt(),
                d.getSignerId(), d.getSignerTitle(), d.getSignedAt(), d.getRecordAt()}) {
            if (v == null) { sb.append("~;"); continue; }
            String x = v instanceof LocalDateTime t ? t.truncatedTo(ChronoUnit.MILLIS).toString() : String.valueOf(v);
            sb.append(x.length()).append(':').append(x).append(';');
        }
        return sb.toString();
    }

    @Override
    public List<Long> finalIds(long afterId, int limit) {
        return docs.selectList(new LambdaQueryWrapper<EmrDocument>().select(EmrDocument::getId)
                        .eq(EmrDocument::getStatus, EmrService.SUBMITTED).gt(EmrDocument::getId, afterId)
                        .orderByAsc(EmrDocument::getId).last("LIMIT " + limit))
                .stream().map(EmrDocument::getId).toList();
    }

    @Override
    public Map<Long, String> labels(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return docs.selectList(new LambdaQueryWrapper<EmrDocument>().select(EmrDocument::getId, EmrDocument::getTitle)
                        .in(EmrDocument::getId, ids))
                .stream().collect(Collectors.toMap(EmrDocument::getId, d -> d.getTitle() == null ? String.valueOf(d.getId()) : d.getTitle()));
    }
}

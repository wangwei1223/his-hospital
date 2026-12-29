package com.his.audit;

import com.his.common.crypto.SmCrypto;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 审计日志哈希链校验与保存期限信息。
 * 校验从第 1 条起逐条重算摘要，发现：内容被改（HASH）、上一条摘要对不上（LINK，插入或替换）、序号缺失（GAP，被删）、
 * 链尾短于链头记录（TAIL，尾部被删），以及链启用后没有链字段的日志（绕过应用直接插入）。
 */
@Service
public class AuditChainService {
    private static final int PAGE = 2000, MAX_BREAKS = 50;
    private final AuditLogMapper mapper;
    private final SmCrypto crypto;
    private final ParamService params;

    public AuditChainService(AuditLogMapper mapper, SmCrypto crypto, ParamService params) {
        this.mapper = mapper; this.crypto = crypto; this.params = params;
    }

    public record Break(String kind, Long seq, String id, LocalDateTime createdAt, String action, String username) {}

    public record ChainReport(boolean ok, int checked, long headSeq, String headHash, LocalDateTime chainStartedAt,
                              int legacy, int unchained, int breakCount, List<Break> breaks) {}

    public record Retention(int total, LocalDateTime oldest, int retainMonths, LocalDateTime retainFrom, boolean covered,
                            boolean deletable) {}

    public ChainReport verify() {
        AuditLogMapper.ChainHead head = mapper.head();
        long upTo = head.lastSeq();
        long expected = 1;
        int checked = 0, breakCount = 0;
        String prev = "GENESIS";
        List<Break> breaks = new ArrayList<>();
        long after = 0;
        while (true) {
            List<AuditLog> page = mapper.chainPage(after, upTo, PAGE);
            if (page.isEmpty()) break;
            for (AuditLog l : page) {
                long seq = l.getChainSeq();
                if (seq != expected) {
                    breakCount++;
                    if (breaks.size() < MAX_BREAKS) breaks.add(new Break("GAP", expected, null, null, null, null));
                }
                if (!prev.equals(l.getPrevHash())) {
                    breakCount++;
                    if (breaks.size() < MAX_BREAKS) breaks.add(brk("LINK", l));
                }
                if (!AuditService.rowHash(crypto, l).equals(l.getRowHash())) {
                    breakCount++;
                    if (breaks.size() < MAX_BREAKS) breaks.add(brk("HASH", l));
                }
                prev = l.getRowHash() == null ? "" : l.getRowHash();
                expected = seq + 1;
                after = seq;
                checked++;
            }
        }
        if (expected - 1 != upTo || (upTo > 0 && !prev.equals(head.lastHash()))) {
            breakCount++;
            if (breaks.size() < MAX_BREAKS) breaks.add(new Break("TAIL", expected - 1, null, null, null, null));
        }
        int unchained = (int) mapper.unchainedSince(head.startedAt());
        if (unchained > 0) breakCount++;
        return new ChainReport(breakCount == 0, checked, upTo, head.lastHash(), head.startedAt(), (int) mapper.legacyCount() - unchained,
                unchained, breakCount, breaks);
    }

    private static Break brk(String kind, AuditLog l) {
        return new Break(kind, l.getChainSeq(), String.valueOf(l.getId()), l.getCreatedAt(), l.getAction(), l.getUsername());
    }

    public Retention retention() {
        int total = Math.toIntExact(mapper.selectCount(null));
        LocalDateTime oldest = mapper.oldest();
        int months = Math.max(6, params.getInt("security.audit.retainMonths", 6));
        LocalDateTime from = LocalDateTime.now().minusMonths(months);
        // 系统中没有删除审计日志的入口，表上有禁止删除的触发器；covered = 已积累满保存期限
        return new Retention(total, oldest, months, from, oldest != null && !oldest.isAfter(from), false);
    }

    public AuditLogMapper.ChainHead head() { return mapper.head(); }
}

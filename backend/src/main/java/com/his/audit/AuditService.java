package com.his.audit;

import com.his.common.crypto.SmCrypto;
import com.his.security.ClientInfo;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 审计日志写入。独立事务：业务回滚时审计记录仍然保留。
 * 每条日志接入哈希链（等保：审计记录防篡改）：锁住链头取连续序号，row_hash = HMAC-SM3(上一条摘要 + 本条全部字段)。
 * 表上有触发器禁止 UPDATE / DELETE / TRUNCATE，系统也不提供删除入口。
 */
@Slf4j
@Service
public class AuditService {
    private final AuditLogMapper mapper;
    private final SmCrypto crypto;
    public AuditService(AuditLogMapper mapper, SmCrypto crypto) { this.mapper = mapper; this.crypto = crypto; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String action, String module, String targetType, String targetId,
                       String detail, boolean success, String error) {
        SessionUser u = CurrentUser.getOrNull();
        record(u == null ? null : u.userId(), u == null ? null : u.username(), u == null ? null : u.orgId(),
                action, module, targetType, targetId, detail, success, error);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Long userId, String username, Long orgId, String action, String module, String targetType,
                       String targetId, String detail, boolean success, String error) {
        try {
            AuditLog l = new AuditLog();
            l.setUserId(userId);
            l.setUsername(truncate(username, 50));
            l.setOrgId(orgId);
            l.setAction(action);
            l.setModule(module);
            l.setTargetType(targetType);
            l.setTargetId(truncate(targetId, 64));
            l.setDetail(truncate(detail, 2000));
            l.setIp(truncate(ClientInfo.ip(), 64));
            l.setUserAgent(ClientInfo.userAgent());
            l.setSuccess(success ? 1 : 0);
            l.setErrorMsg(truncate(error, 500));
            // 截到毫秒：数据库存微秒，避免不同平台纳秒精度导致读回后摘要不一致
            l.setCreatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS));
            l.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
            AuditLogMapper.ChainHead head = mapper.lockHead();
            long seq = head.lastSeq() + 1;
            l.setChainSeq(seq);
            l.setPrevHash(head.lastHash());
            l.setRowHash(rowHash(crypto, l));
            mapper.insert(l);
            mapper.advance(seq, l.getRowHash());
        } catch (Exception e) {
            // 审计写入失败不得静默：记录到应用日志，便于告警
            log.error("AUDIT WRITE FAILED action={} target={}:{}", action, targetType, targetId, e);
        }
    }

    /** 本条日志的链摘要。字段按"长度:值;"拼接（空值记 ~;），避免字段边界被挪动后摘要不变。 */
    static String rowHash(SmCrypto crypto, AuditLog l) {
        Object[] parts = {l.getChainSeq(), l.getPrevHash(), l.getId(), l.getOrgId(), l.getUserId(), l.getUsername(),
                l.getAction(), l.getModule(), l.getTargetType(), l.getTargetId(), l.getDetail(), l.getIp(),
                l.getUserAgent(), l.getSuccess(), l.getErrorMsg(), l.getCreatedAt()};
        StringBuilder sb = new StringBuilder("AUDIT|");
        for (Object v : parts) {
            if (v == null) { sb.append("~;"); continue; }
            String x = String.valueOf(v);
            sb.append(x.length()).append(':').append(x).append(';');
        }
        return crypto.mac(sb.toString());
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}

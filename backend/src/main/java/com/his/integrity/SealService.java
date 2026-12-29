package com.his.integrity;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.audit.AuditService;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.integrity.IntegrityEntities.Seal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 关键单据防篡改封签（SRS 7.3 数据完整性）。
 * 单据进入终态时由业务模块调用 {@link #seal}，在业务事务内计算 HMAC-SM3 封签；校验时按封签时的明细 ID 用当前数据重算。
 * 密钥只在服务端，直接改库的人无法同时伪造封签。
 */
@Slf4j
@Service
public class SealService {
    public static final String SETTLEMENT = "SETTLEMENT", EMR_DOC = "EMR_DOC";
    public static final String OK = "OK", TAMPERED = "TAMPERED", UNSEALED = "UNSEALED", VOID = "VOID", MISSING = "MISSING";
    private static final int PAGE = 500, MAX_ISSUES = 200;

    private final Map<String, SealSource> sources = new LinkedHashMap<>();
    private final IntegrityMappers.SealMapper seals;
    private final SmCrypto crypto;
    private final AuditService audit;

    public SealService(List<SealSource> list, IntegrityMappers.SealMapper seals, SmCrypto crypto, AuditService audit) {
        list.forEach(s -> sources.put(s.bizType(), s));
        this.seals = seals; this.crypto = crypto; this.audit = audit;
    }

    public record Status(String bizType, String bizId, String state, LocalDateTime sealedAt, boolean baseline) {}
    public record Issue(String bizType, String bizId, String label, String state, LocalDateTime sealedAt) {}
    public record Report(String bizType, int checked, int ok, int tampered, int unsealed, List<Issue> issues) {}

    public Set<String> types() { return sources.keySet(); }

    /** 封签或重新封签（在业务事务内调用）。 */
    public void seal(String type, long id) { doSeal(type, id, false); }

    private boolean doSeal(String type, long id, boolean baseline) {
        SealSource s = src(type);
        String members = s.members(id);
        String canon = s.canonical(id, members);
        if (canon == null) return false;
        Seal row = find(type, id);
        boolean fresh = row == null;
        if (fresh) {
            row = new Seal();
            row.setBizType(type);
            row.setBizId(id);
        }
        row.setMembers(members);
        row.setSeal(mac(type, id, members, canon));
        row.setStatus(Seal.ACTIVE);
        row.setBaseline(baseline ? 1 : 0);
        row.setSealedAt(LocalDateTime.now());
        row.setVoidAt(null);
        row.setVoidReason(null);
        if (fresh) seals.insert(row); else seals.updateById(row);
        return true;
    }

    /**
     * 撤封：单据合法地回到可编辑状态（如病历退回修改）。撤封前先校验，已不一致的记审计告警，
     * 避免"先改库、再走退回流程重新封签"把篡改洗白。
     */
    public void voidSeal(String type, long id, String reason) {
        Seal row = find(type, id);
        if (row == null || Seal.VOID.equals(row.getStatus())) return;
        String st = state(row);
        if (!OK.equals(st)) alarm(type, id, st, "void");
        row.setStatus(Seal.VOID);
        row.setVoidAt(LocalDateTime.now());
        row.setVoidReason(reason == null ? null : reason.length() > 200 ? reason.substring(0, 200) : reason);
        seals.updateById(row);
    }

    /** 合法批量改动（如患者合并）前调用：返回其中封签有效的单据；不一致的记审计告警且之后不重新封签。 */
    public List<Long> intactBefore(String type, Collection<Long> ids) {
        List<Long> ok = new ArrayList<>();
        for (Long id : ids) {
            Seal row = find(type, id);
            if (row == null || Seal.VOID.equals(row.getStatus())) continue;
            String st = state(row);
            if (OK.equals(st)) ok.add(id); else alarm(type, id, st, "rebind");
        }
        return ok;
    }

    /** 合法改动后对改动前有效的单据重新封签。 */
    public void resealAll(String type, Collection<Long> ids) {
        for (Long id : ids) seal(type, id);
    }

    public Status status(String type, long id) {
        Seal row = find(type, id);
        if (row == null) return new Status(type, String.valueOf(id), UNSEALED, null, false);
        return new Status(type, String.valueOf(id), state(row), row.getSealedAt(), Integer.valueOf(1).equals(row.getBaseline()));
    }

    /** 全量校验一类单据：终态单据逐张校验（缺封签算异常），再校验其余有效封签（单据被改回非终态也能发现）。 */
    public Report verifyAll(String type) {
        SealSource s = src(type);
        int checked = 0, ok = 0, tampered = 0, unsealed = 0;
        List<Issue> issues = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        long after = 0;
        while (true) {
            List<Long> ids = s.finalIds(after, PAGE);
            if (ids.isEmpty()) break;
            Map<Long, Seal> rows = findAll(type, ids);
            Map<Long, String> bad = new LinkedHashMap<>();
            for (Long id : ids) {
                seen.add(id);
                checked++;
                Seal row = rows.get(id);
                String st = row == null ? UNSEALED : state(row);
                if (OK.equals(st)) ok++;
                else {
                    if (UNSEALED.equals(st) || VOID.equals(st)) unsealed++; else tampered++;
                    bad.put(id, st);
                }
            }
            addIssues(s, type, bad, rows, issues);
            after = ids.get(ids.size() - 1);
        }
        long afterSeal = 0;
        while (true) {
            List<Seal> page = seals.selectList(new LambdaQueryWrapper<Seal>().eq(Seal::getBizType, type)
                    .eq(Seal::getStatus, Seal.ACTIVE).gt(Seal::getId, afterSeal).orderByAsc(Seal::getId).last("LIMIT " + PAGE));
            if (page.isEmpty()) break;
            Map<Long, String> bad = new LinkedHashMap<>();
            Map<Long, Seal> rows = new HashMap<>();
            for (Seal row : page) {
                afterSeal = row.getId();
                if (seen.contains(row.getBizId())) continue;
                checked++;
                String st = state(row);
                if (OK.equals(st)) ok++;
                else { tampered++; bad.put(row.getBizId(), st); rows.put(row.getBizId(), row); }
            }
            addIssues(s, type, bad, rows, issues);
        }
        return new Report(type, checked, ok, tampered, unsealed, issues);
    }

    /** 上线时为存量终态单据补建封签（只做一次，记 baseline=1）。返回补建张数。 */
    public int baseline(String type) {
        SealSource s = src(type);
        int n = 0;
        long after = 0;
        while (true) {
            List<Long> ids = s.finalIds(after, PAGE);
            if (ids.isEmpty()) break;
            Map<Long, Seal> rows = findAll(type, ids);
            for (Long id : ids) if (!rows.containsKey(id) && doSeal(type, id, true)) n++;
            after = ids.get(ids.size() - 1);
        }
        return n;
    }

    // ------------------------------------------------------------------ 内部

    private void addIssues(SealSource s, String type, Map<Long, String> bad, Map<Long, Seal> rows, List<Issue> issues) {
        if (bad.isEmpty() || issues.size() >= MAX_ISSUES) return;
        Map<Long, String> labels = s.labels(bad.keySet());
        for (var e : bad.entrySet()) {
            if (issues.size() >= MAX_ISSUES) break;
            Seal row = rows.get(e.getKey());
            issues.add(new Issue(type, String.valueOf(e.getKey()), labels.get(e.getKey()), e.getValue(),
                    row == null ? null : row.getSealedAt()));
        }
    }

    private String state(Seal row) {
        if (Seal.VOID.equals(row.getStatus())) return VOID;
        String canon = src(row.getBizType()).canonical(row.getBizId(), row.getMembers());
        if (canon == null) return MISSING;
        return mac(row.getBizType(), row.getBizId(), row.getMembers(), canon).equals(row.getSeal()) ? OK : TAMPERED;
    }

    private void alarm(String type, long id, String state, String when) {
        log.error("SEAL BROKEN type={} id={} state={} at {}", type, id, state, when);
        audit.record("SEAL_BROKEN", "INTEGRITY", type, String.valueOf(id), state + " (" + when + ")", false, state);
    }

    private String mac(String type, long id, String members, String canon) {
        return crypto.mac("SEAL|" + type + "|" + id + "|" + (members == null ? "" : members) + "|" + canon);
    }

    private Seal find(String type, long id) {
        return seals.selectOne(new LambdaQueryWrapper<Seal>().eq(Seal::getBizType, type).eq(Seal::getBizId, id));
    }

    private Map<Long, Seal> findAll(String type, Collection<Long> ids) {
        Map<Long, Seal> m = new HashMap<>();
        if (ids.isEmpty()) return m;
        for (Seal s : seals.selectList(new LambdaQueryWrapper<Seal>().eq(Seal::getBizType, type).in(Seal::getBizId, ids)))
            m.put(s.getBizId(), s);
        return m;
    }

    private SealSource src(String type) {
        SealSource s = sources.get(type);
        if (s == null) throw new BizException("error.validation", "bizType");
        return s;
    }
}

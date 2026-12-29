package com.his.ext;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 接口日志：独立事务写入，业务回滚时日志仍保留（用于对账与排查）。 */
@Slf4j
@Service
public class ExtCallLogService {
    private final ExtCallLog.ExtCallLogMapper mapper;
    private final JsonMapper json;

    public ExtCallLogService(ExtCallLog.ExtCallLogMapper mapper, JsonMapper json) { this.mapper = mapper; this.json = json; }

    public record Entry(ExtSystem system, String direction, String interfaceCode, String bizType, String bizKey, String msgId,
                        boolean success, String errCode, String errMsg, long durationMs, String request, String response) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Entry e) {
        try {
            ExtCallLog l = new ExtCallLog();
            l.setSystemCode(e.system().name());
            l.setDirection(e.direction());
            l.setInterfaceCode(e.interfaceCode());
            l.setBizType(cut(e.bizType(), 32));
            l.setBizKey(cut(e.bizKey(), 64));
            l.setMsgId(cut(e.msgId(), 64));
            l.setSuccess(e.success() ? 1 : 0);
            l.setErrCode(cut(e.errCode(), 32));
            l.setErrMsg(cut(e.errMsg(), 500));
            l.setDurationMs((int) Math.min(Integer.MAX_VALUE, e.durationMs()));
            l.setRequestBody(PayloadMasker.mask(json, e.request()));
            l.setResponseBody(PayloadMasker.mask(json, e.response()));
            mapper.insert(l);
        } catch (RuntimeException ex) {
            // 日志失败不影响业务，但要留痕
            log.error("Failed to record ext call log {} {}", e.system(), e.interfaceCode(), ex);
        }
    }

    private static String cut(String s, int n) { return s == null || s.length() <= n ? s : s.substring(0, n); }

    public record LogRow(Long id, String systemCode, String direction, String interfaceCode, String bizType, String bizKey,
                         String msgId, boolean success, String errCode, String errMsg, int durationMs, LocalDateTime createdAt) {}

    public PageResult<LogRow> page(PageQuery q, String system, String interfaceCode, Boolean success, String keyword,
                                   LocalDate from, LocalDate to) {
        var w = new LambdaQueryWrapper<ExtCallLog>()
                .select(ExtCallLog.class, f -> !f.getColumn().equals("request_body") && !f.getColumn().equals("response_body"))
                .eq(system != null && !system.isBlank(), ExtCallLog::getSystemCode, system)
                .eq(interfaceCode != null && !interfaceCode.isBlank(), ExtCallLog::getInterfaceCode, interfaceCode)
                .eq(success != null, ExtCallLog::getSuccess, Boolean.TRUE.equals(success) ? 1 : 0)
                .and(keyword != null && !keyword.isBlank(), x -> x.eq(ExtCallLog::getBizKey, keyword.trim()).or().eq(ExtCallLog::getMsgId, keyword.trim()))
                .ge(from != null, ExtCallLog::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, ExtCallLog::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(ExtCallLog::getCreatedAt);
        return PageResult.of(mapper.selectPage(q.toPage(), w), l -> new LogRow(l.getId(), l.getSystemCode(), l.getDirection(),
                l.getInterfaceCode(), l.getBizType(), l.getBizKey(), l.getMsgId(), l.getSuccess() == 1, l.getErrCode(), l.getErrMsg(),
                l.getDurationMs(), l.getCreatedAt()));
    }

    public ExtCallLog get(Long id) {
        ExtCallLog l = mapper.selectById(id);
        if (l == null) throw BizException.notFound("extCallLog");
        return l;
    }

    public record Stat(String systemCode, long total, long failed, long avgMs) {}

    /** 今日各系统调用量、失败数、平均耗时。 */
    public List<Stat> todayStats() {
        List<ExtCallLog> today = mapper.selectList(new LambdaQueryWrapper<ExtCallLog>()
                .select(ExtCallLog::getSystemCode, ExtCallLog::getSuccess, ExtCallLog::getDurationMs)
                .ge(ExtCallLog::getCreatedAt, LocalDate.now().atStartOfDay()));
        Map<String, long[]> m = new TreeMap<>();
        for (ExtCallLog l : today) {
            long[] a = m.computeIfAbsent(l.getSystemCode(), k -> new long[3]);
            a[0]++;
            if (l.getSuccess() == 0) a[1]++;
            a[2] += l.getDurationMs() == null ? 0 : l.getDurationMs();
        }
        List<Stat> out = new ArrayList<>();
        m.forEach((k, a) -> out.add(new Stat(k, a[0], a[1], a[0] == 0 ? 0 : a[2] / a[0])));
        return out;
    }
}

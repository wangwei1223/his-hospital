package com.his.sim;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.ext.ExtSystem;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

/**
 * 模拟服务参数。每个参数有默认值，界面上修改后写入 sim_setting。
 * 通用参数：latencyMs 响应延时；failureRate 随机失败率（%）；failNext 接下来 N 次调用失败；
 * failMode ERROR 返回错误（未处理）/ TIMEOUT 已处理但应答丢失（结果未知）。
 */
@Service
public class SimSettings {
    public record Def(String key, String type, String defaultValue, String zh, String en) {}

    private static final List<Def> COMMON = List.of(
            new Def("latencyMs", "INT", "150", "响应延时（毫秒）", "Response latency (ms)"),
            new Def("failureRate", "INT", "0", "随机失败率（%）", "Random failure rate (%)"),
            new Def("failNext", "INT", "0", "接下来 N 次调用失败", "Fail the next N calls"),
            new Def("failMode", "ENUM:ERROR,TIMEOUT", "ERROR", "失败方式：ERROR 返回错误 / TIMEOUT 已处理但超时", "Failure mode: ERROR reply / TIMEOUT after processing"));
    private static final Map<ExtSystem, List<Def>> SPECIFIC = Map.of(
            ExtSystem.INSURANCE, List.of(
                    new Def("unknownListPolicy", "ENUM:SELF_PAY,ERROR", "SELF_PAY", "目录外项目：SELF_PAY 按自费 / ERROR 报错", "Items not in the list: SELF_PAY or ERROR"),
                    new Def("dedc310", "DECIMAL", "200", "职工门诊起付线（元/年）", "Employee outpatient deductible (CNY/yr)"),
                    new Def("ratio310", "DECIMAL", "0.70", "职工门诊统筹支付比例", "Employee outpatient pooled-fund ratio"),
                    new Def("cap310", "DECIMAL", "3000", "职工门诊统筹年度限额（元）", "Employee outpatient annual cap (CNY)"),
                    new Def("dedc390", "DECIMAL", "100", "居民门诊起付线（元/年）", "Resident outpatient deductible (CNY/yr)"),
                    new Def("ratio390", "DECIMAL", "0.50", "居民门诊统筹支付比例", "Resident outpatient pooled-fund ratio"),
                    new Def("cap390", "DECIMAL", "1500", "居民门诊统筹年度限额（元）", "Resident outpatient annual cap (CNY)")),
            ExtSystem.PAYMENT, List.of(
                    new Def("autoPaySeconds", "INT", "5", "扫码订单自动支付成功（秒，0 表示手动）", "Auto-pay QR orders after (s, 0 = manual)"),
                    new Def("notifyDelaySeconds", "INT", "1", "支付结果通知延时（秒）", "Payment notification delay (s)")),
            ExtSystem.EINVOICE, List.of(),
            ExtSystem.LIS, List.of(
                    new Def("autoReceiveSeconds", "INT", "20", "标本送达后自动签收（秒，0 表示手动）", "Auto-receive specimens after (s, 0 = manual)"),
                    new Def("autoReportSeconds", "INT", "40", "签收后自动出报告（秒，0 表示手动）", "Auto-report after receipt (s, 0 = manual)"),
                    new Def("abnormalRate", "INT", "30", "自动报告中异常结果比例（%）", "Share of abnormal auto reports (%)"),
                    new Def("criticalRate", "INT", "5", "自动报告中危急值比例（%）", "Share of critical-value auto reports (%)")),
            ExtSystem.PACS, List.of(
                    new Def("autoExamSeconds", "INT", "30", "收到申请后自动完成检查（秒，0 表示手动）", "Auto-complete exams after (s, 0 = manual)"),
                    new Def("autoReportSeconds", "INT", "40", "检查完成后自动出报告（秒，0 表示手动）", "Auto-report after the exam (s, 0 = manual)"),
                    new Def("abnormalRate", "INT", "30", "自动报告中异常结果比例（%）", "Share of abnormal auto reports (%)"),
                    new Def("criticalRate", "INT", "5", "自动报告中危急值比例（%）", "Share of critical-value auto reports (%)")));

    private final SimSetting.SimSettingMapper mapper;

    public SimSettings(SimSetting.SimSettingMapper mapper) { this.mapper = mapper; }

    public List<Def> defs(ExtSystem s) {
        List<Def> l = new ArrayList<>(COMMON);
        l.addAll(SPECIFIC.getOrDefault(s, List.of()));
        return l;
    }

    private Def def(ExtSystem s, String key) {
        return defs(s).stream().filter(d -> d.key().equals(key)).findFirst()
                .orElseThrow(() -> new BizException("error.validation", key));
    }

    public Map<String, String> values(ExtSystem s) {
        Map<String, String> m = new LinkedHashMap<>();
        defs(s).forEach(d -> m.put(d.key(), d.defaultValue()));
        mapper.selectList(new LambdaQueryWrapper<SimSetting>().eq(SimSetting::getSystemCode, s.name()))
                .forEach(x -> { if (m.containsKey(x.getSettingKey())) m.put(x.getSettingKey(), x.getSettingValue()); });
        return m;
    }

    public String get(ExtSystem s, String key) { return values(s).get(key); }
    public int integer(ExtSystem s, String key) { return Integer.parseInt(get(s, key)); }
    public BigDecimal decimal(ExtSystem s, String key) { return new BigDecimal(get(s, key)); }

    /** 批量保存：任何一项不合法则全部不保存（内部调用 set 不经代理，与本方法同一事务）。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void setAll(ExtSystem s, Map<String, String> values) {
        values.forEach((k, v) -> set(s, k, v));
    }

    /** 保存（校验类型与取值范围）。独立事务：模拟调用失败回滚时，failNext 的递减也要保留。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void set(ExtSystem s, String key, String value) {
        Def d = def(s, key);
        String v = value == null ? "" : value.trim();
        try {
            switch (d.type().split(":")[0]) {
                case "INT" -> { int n = Integer.parseInt(v); if (n < 0 || n > 600000) throw new NumberFormatException(); }
                case "DECIMAL" -> { if (new BigDecimal(v).signum() < 0) throw new NumberFormatException(); }
                case "ENUM" -> { if (!Arrays.asList(d.type().substring(5).split(",")).contains(v)) throw new NumberFormatException(); }
                default -> { }
            }
        } catch (NumberFormatException e) {
            throw new BizException("error.validation", key);
        }
        if (key.endsWith("Rate") && Integer.parseInt(v) > 100) throw new BizException("error.validation", key);
        if (key.startsWith("ratio") && new BigDecimal(v).compareTo(BigDecimal.ONE) > 0) throw new BizException("error.validation", key);
        SimSetting row = mapper.selectOne(new LambdaQueryWrapper<SimSetting>().eq(SimSetting::getSystemCode, s.name()).eq(SimSetting::getSettingKey, key));
        if (row == null) {
            row = new SimSetting();
            row.setSystemCode(s.name());
            row.setSettingKey(key);
            row.setSettingValue(v);
            mapper.insert(row);
        } else {
            row.setSettingValue(v);
            mapper.updateById(row);
        }
    }
}

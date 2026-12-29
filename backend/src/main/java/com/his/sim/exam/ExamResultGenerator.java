package com.his.sim.exam;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 模拟出报告：检验按指标库（sim/lis-panels.json）生成数值并判定 H/L/HH/LL，检查与病理按模板（sim/exam-reports.json）生成文字报告。
 * mode：NORMAL 全部正常 / ABNORMAL 有异常 / CRITICAL 含危急值（模板或指标没有危急定义时按异常处理）。
 */
@Component
public class ExamResultGenerator {
    public static final String NORMAL = "NORMAL", ABNORMAL = "ABNORMAL", CRITICAL = "CRITICAL";
    private final JsonNode panels;
    private final JsonNode templates;

    public ExamResultGenerator(JsonMapper json) throws IOException {
        try (InputStream a = new ClassPathResource("sim/lis-panels.json").getInputStream();
             InputStream b = new ClassPathResource("sim/exam-reports.json").getInputStream()) {
            this.panels = json.readTree(a);
            this.templates = json.readTree(b).path("templates");
        }
    }

    public record Item(String code, String name) {}

    public record Result(String itemCode, String code, String name, String nameEn, String value, String unit, String refRange, String flag) {}

    /** 文字报告。 */
    public record Text(String findings, String impression, String flag, String reporter, String verifier) {}

    public boolean hasPanel(String itemCode) { return panels.has(itemCode); }

    /** 检验：对所有有指标库的项目生成结果。female 决定性别相关的参考范围。 */
    public List<Result> lab(List<Item> items, String mode, boolean female) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        List<Result> out = new ArrayList<>();
        List<int[]> numeric = new ArrayList<>();     // [index in out, has crit]
        List<Integer> quals = new ArrayList<>(), critQuals = new ArrayList<>();
        List<JsonNode> defs = new ArrayList<>();
        for (Item it : items) {
            for (JsonNode d : panels.path(it.code())) {
                String type = d.path("type").asString("NUM");
                String value, range;
                switch (type) {
                    case "QUAL" -> {
                        value = d.path("normal").asString();
                        range = d.path("normal").asString();
                        quals.add(out.size());
                        if (d.path("critical").asBoolean(false)) critQuals.add(out.size());
                    }
                    case "ENUM" -> {
                        JsonNode vs = d.path("values");
                        value = vs.get(rnd.nextInt(vs.size())).asString();
                        range = null;
                    }
                    default -> {
                        double lo = low(d, female), hi = high(d, female);
                        double span = hi - lo;
                        value = fmt(lo + span * (0.15 + 0.7 * rnd.nextDouble()), d);
                        range = fmt(lo, d) + "-" + fmt(hi, d);
                        numeric.add(new int[]{out.size(), d.has("critLow") || d.has("critHigh") ? 1 : 0});
                    }
                }
                out.add(new Result(it.code(), d.path("code").asString(), d.path("name").asString(), d.path("nameEn").asString(null),
                        value, d.path("unit").asString(null), range, null));
                defs.add(d);
            }
        }
        if (NORMAL.equals(mode)) return out;
        boolean critDone = false;
        if (CRITICAL.equals(mode)) {
            List<int[]> crit = numeric.stream().filter(x -> x[1] == 1).toList();
            if (!crit.isEmpty()) {
                int idx = crit.get(rnd.nextInt(crit.size()))[0];
                JsonNode d = defs.get(idx);
                boolean up = d.has("critHigh") && (!d.has("critLow") || rnd.nextBoolean());
                double v = up ? d.path("critHigh").asDouble() * (1.05 + 0.2 * rnd.nextDouble())
                        : d.path("critLow").asDouble() * (0.75 + 0.15 * rnd.nextDouble());
                out.set(idx, with(out.get(idx), fmt(v, d), up ? "HH" : "LL"));
                critDone = true;
            } else if (!critQuals.isEmpty()) {
                int idx = critQuals.get(rnd.nextInt(critQuals.size()));
                out.set(idx, with(out.get(idx), defs.get(idx).path("abnormal").asString(), "AA"));
                critDone = true;
            }
        }
        // 异常：随机 1~3 个指标偏高 / 偏低或定性阳性（危急模式下另加 0~1 个）
        List<Integer> pool = new ArrayList<>();
        numeric.forEach(x -> pool.add(x[0]));
        pool.addAll(quals);
        Collections.shuffle(pool);
        int n = critDone ? rnd.nextInt(2) : 1 + rnd.nextInt(Math.min(3, Math.max(1, pool.size())));
        int done = 0;
        for (int idx : pool) {
            if (done >= n) break;
            if (out.get(idx).flag() != null) continue;
            JsonNode d = defs.get(idx);
            if ("QUAL".equals(d.path("type").asString("NUM"))) {
                out.set(idx, with(out.get(idx), d.path("abnormal").asString(), "A"));
            } else {
                double lo = low(d, female), hi = high(d, female), span = Math.max(hi - lo, Math.abs(hi) * 0.1);
                boolean up = lo <= 0 || rnd.nextInt(3) > 0;
                double v = up ? hi + span * (0.1 + 0.5 * rnd.nextDouble()) : lo - (lo * (0.08 + 0.2 * rnd.nextDouble()));
                if (up && d.has("critHigh")) v = Math.min(v, d.path("critHigh").asDouble() * 0.95);
                if (!up && d.has("critLow")) v = Math.max(v, d.path("critLow").asDouble() * 1.05);
                out.set(idx, with(out.get(idx), fmt(v, d), up ? "H" : "L"));
            }
            done++;
        }
        return out;
    }

    /** 检查 / 病理文字报告：多项目时逐项出所见与意见。 */
    public Text text(List<Item> items, String mode) {
        StringBuilder f = new StringBuilder(), i = new StringBuilder();
        String flag = null, reporter = null, verifier = null;
        boolean multi = items.size() > 1;
        boolean first = true;
        for (Item it : items) {
            JsonNode t = template(it);
            JsonNode part = t.path("normal");
            if (!NORMAL.equals(mode) && first) {
                // 只让第一个项目异常，其余正常，贴近实际
                if (CRITICAL.equals(mode) && t.has("critical")) { part = t.path("critical"); flag = "AA"; }
                else { part = t.path("abnormal"); flag = "A"; }
            }
            first = false;
            String head = multi ? "【" + it.name() + "】" : "";
            f.append(f.isEmpty() ? "" : "\n").append(head).append(part.path("f").asString().replace("{item}", it.name()));
            i.append(i.isEmpty() ? "" : "\n").append(head).append(part.path("i").asString().replace("{item}", it.name()));
            if (reporter == null) { reporter = t.path("reporter").asString(); verifier = t.path("verifier").asString(); }
        }
        return new Text(f.toString(), i.toString(), flag, reporter, verifier);
    }

    private JsonNode template(Item it) {
        for (JsonNode t : templates) {
            for (JsonNode m : t.path("match")) {
                String k = m.asString();
                if (k.isEmpty() || k.equals(it.code()) || (it.name() != null && it.name().contains(k))) return t;
            }
        }
        return templates.get(templates.size() - 1);
    }

    private static double low(JsonNode d, boolean female) { return female && d.has("lowF") ? d.path("lowF").asDouble() : d.path("low").asDouble(); }

    private static double high(JsonNode d, boolean female) { return female && d.has("highF") ? d.path("highF").asDouble() : d.path("high").asDouble(); }

    private static String fmt(double v, JsonNode d) {
        double x = d.path("low").asDouble() >= 0 ? Math.max(v, 0) : v;
        return BigDecimal.valueOf(x).setScale(d.path("dp").asInt(1), RoundingMode.HALF_UP).toPlainString();
    }

    private static Result with(Result r, String value, String flag) {
        return new Result(r.itemCode(), r.code(), r.name(), r.nameEn(), value, r.unit(), r.refRange(), flag);
    }
}

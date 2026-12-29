package com.his.emr;

import com.his.emr.EmrQcService.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 书写时限与内容规则的计算（不连数据库）。 */
class EmrTimeRuleTest {
    static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 1, 8, 0);   // 入科时间
    static final List<Rule> RULES = List.of(
            new Rule("T_ADMISSION", "TIME", "ADMISSION_RECORD", "WARD_IN", null, 24, null, null, "入院记录", "Admission"),
            new Rule("T_FIRST_COURSE", "TIME", "FIRST_COURSE", "WARD_IN", null, 8, null, null, "首次病程", "First"),
            new Rule("T_FIRST_ROUND", "TIME", "WARD_ROUND", "WARD_IN", null, 48, null, null, "首次查房", "Round"),
            new Rule("T_COURSE_CRITICAL", "TIME", "DAILY_COURSE", "PROGRESS", "CRITICAL", 24, null, null, "病危", "Critical"),
            new Rule("T_COURSE_SERIOUS", "TIME", "DAILY_COURSE", "PROGRESS", "SERIOUS", 48, null, null, "病重", "Serious"),
            new Rule("T_COURSE_STABLE", "TIME", "DAILY_COURSE", "PROGRESS", "STABLE", 72, null, null, "稳定", "Stable"),
            new Rule("T_TRANSFER_OUT", "TIME", "TRANSFER_NOTE", "TRANSFER_OUT", null, 0, null, null, "转出", "Out"),
            new Rule("T_TRANSFER_IN", "TIME", "TRANSFER_NOTE", "TRANSFER_IN", null, 24, null, null, "转入", "In"),
            new Rule("T_DISCHARGE", "TIME", "DISCHARGE_RECORD", "DISCHARGE", null, 24, null, null, "出院", "Discharge"),
            new Rule("T_DEATH", "TIME", "DEATH_RECORD", "DEATH", null, 24, null, null, "死亡", "Death"),
            new Rule("F_CC_LEN", "FIELD", "ADMISSION_RECORD", null, null, null, "CHIEF_COMPLAINT", 20, "主诉", "CC"),
            new Rule("F_ADM_PE", "FIELD", "ADMISSION_RECORD", null, null, null, "PHYSICAL_EXAM", null, "体检", "PE"));

    static long ids = 1;

    static Doc doc(String type, LocalDateTime created, LocalDateTime submitted, Map<String, StructuredExtractor.Value> s) {
        return new Doc(ids++, type, type, submitted == null ? "DRAFT" : "SUBMITTED", 100L, created, created, submitted, s);
    }

    static Doc doc(String type, LocalDateTime at) { return doc(type, at, at, Map.of()); }

    static Adm inWard() { return new Adm(1L, "IN_WARD", 100L, T0, null, null, null, null); }

    static Item find(List<Item> items, String code) {
        return items.stream().filter(i -> i.ruleCode().equals(code)).findFirst().orElse(null);
    }

    static List<Item> all(List<Item> items, String code) { return items.stream().filter(i -> i.ruleCode().equals(code)).toList(); }

    @Test
    void stateByDeadline() {
        LocalDateTime dl = T0.plusHours(24);
        assertThat(EmrQcService.state(dl, dl, T0, 4)).isEqualTo("DONE");
        assertThat(EmrQcService.state(dl, dl.plusMinutes(1), T0, 4)).isEqualTo("LATE");
        assertThat(EmrQcService.state(dl, null, dl.plusMinutes(1), 4)).isEqualTo("OVERDUE");
        assertThat(EmrQcService.state(dl, null, dl.minusHours(4), 4)).isEqualTo("SOON");
        assertThat(EmrQcService.state(dl, null, dl.minusHours(5), 4)).isEqualTo("DUE");
        assertThat(EmrQcService.state(null, null, T0, 4)).isEqualTo("SOON");
    }

    @Test
    void wardInRules() {
        // 入院 10 小时：首次病程未写已超时，入院记录草稿未提交为待完成，查房还早
        List<Doc> docs = List.of(doc("ADMISSION_RECORD", T0.plusHours(2), null, Map.of()));
        List<Item> r = EmrQcService.evaluate(inWard(), docs, List.of(), List.of(), RULES, T0.plusHours(10), 4);
        assertThat(find(r, "T_FIRST_COURSE").state()).isEqualTo("OVERDUE");
        assertThat(find(r, "T_ADMISSION").state()).isEqualTo("DUE");
        assertThat(find(r, "T_ADMISSION").docId()).isEqualTo(docs.getFirst().id());
        assertThat(find(r, "T_FIRST_ROUND").state()).isEqualTo("DUE");
        assertThat(find(r, "T_DISCHARGE")).isNull();
        // 入院记录 25 小时后才首次提交：超时完成
        List<Doc> late = List.of(doc("ADMISSION_RECORD", T0.plusHours(2), T0.plusHours(25), Map.of()));
        assertThat(find(EmrQcService.evaluate(inWard(), late, List.of(), List.of(), RULES, T0.plusHours(30), 4), "T_ADMISSION").state())
                .isEqualTo("LATE");
    }

    @Test
    void notInWardYet() {
        Adm a = new Adm(1L, "REGISTERED", 100L, null, null, null, null, null);
        assertThat(EmrQcService.evaluate(a, List.of(), List.of(), List.of(), RULES, T0, 4)).isEmpty();
    }

    @Test
    void progressIntervalStable() {
        // 首次病程 T0+6h，日常病程 +2 天、+6 天（间隔 4 天 > 3 天 → 超时完成），现在 +8 天（距上次 2 天，下次截止 +9 天）
        List<Doc> docs = List.of(doc("FIRST_COURSE", T0.plusHours(6)), doc("DAILY_COURSE", T0.plusDays(2)),
                doc("DAILY_COURSE", T0.plusDays(6)));
        List<Item> r = EmrQcService.evaluate(inWard(), docs, List.of(), List.of(), RULES, T0.plusDays(8), 4);
        List<Item> p = all(r, "T_COURSE_STABLE");
        assertThat(p).hasSize(2);
        assertThat(p.get(0).state()).isEqualTo("LATE");
        assertThat(p.get(0).anchorAt()).isEqualTo(T0.plusDays(2));
        assertThat(p.get(0).deadline()).isEqualTo(T0.plusDays(5));
        assertThat(p.get(1).state()).isEqualTo("DUE");
        assertThat(p.get(1).deadline()).isEqualTo(T0.plusDays(9));
    }

    @Test
    void progressIntervalByCondition() {
        // 第 1 天 20 点开病危：从病危起 24 小时内要有病程记录
        List<Doc> docs = List.of(doc("FIRST_COURSE", T0.plusHours(6)));
        List<Cond> conds = List.of(new Cond("CRITICAL", T0.plusHours(12), null));
        List<Item> r = EmrQcService.evaluate(inWard(), docs, List.of(), conds, RULES, T0.plusHours(37), 4);
        Item it = find(r, "T_COURSE_CRITICAL");
        assertThat(it).isNotNull();
        assertThat(it.deadline()).isEqualTo(T0.plusHours(36));
        assertThat(it.state()).isEqualTo("OVERDUE");
        // 病重停止后恢复 3 天
        List<Cond> past = List.of(new Cond("SERIOUS", T0, T0.plusHours(5)));
        Item stable = find(EmrQcService.evaluate(inWard(), docs, List.of(), past, RULES, T0.plusHours(10), 4), "T_COURSE_STABLE");
        assertThat(stable.deadline()).isEqualTo(T0.plusHours(6 + 72));
        assertThat(EmrQcService.stateAt(List.of(new Cond("SERIOUS", T0, null), new Cond("CRITICAL", T0, null)), T0.plusHours(1)))
                .isEqualTo("CRITICAL");
    }

    @Test
    void progressStopsAtDischarge() {
        LocalDateTime out = T0.plusDays(2);
        Adm a = new Adm(1L, "DISCHARGED", 100L, T0, out, "1", null, null);
        List<Doc> docs = List.of(doc("FIRST_COURSE", T0.plusHours(6)));
        List<Item> r = EmrQcService.evaluate(a, docs, List.of(), List.of(), RULES, T0.plusDays(10), 4);
        assertThat(find(r, "T_COURSE_STABLE")).isNull();   // 出院前没到 3 天
        assertThat(find(r, "T_DISCHARGE").state()).isEqualTo("OVERDUE");
        assertThat(find(r, "T_DEATH")).isNull();
        Adm dead = new Adm(1L, "DISCHARGED", 100L, T0, out, "5", null, null);
        List<Item> d = EmrQcService.evaluate(dead, List.of(doc("FIRST_COURSE", T0.plusHours(6)), doc("DEATH_RECORD", out.plusHours(3))),
                List.of(), List.of(), RULES, T0.plusDays(10), 4);
        assertThat(find(d, "T_DEATH").state()).isEqualTo("DONE");
        assertThat(find(d, "T_DISCHARGE")).isNull();
    }

    static Map<String, StructuredExtractor.Value> transferType(String code) {
        return Map.of("TRANSFER_TYPE", new StructuredExtractor.Value(code, code, "select"));
    }

    @Test
    void transfers() {
        // 内科 100 入科 T0，+1 天转出，+1 天 2 小时外科 300 接收
        LocalDateTime out = T0.plusDays(1), in = out.plusHours(2);
        List<Stay> stays = List.of(new Stay(100L, T0, out, "WARD_IN"), new Stay(300L, in, null, "TRANSFER"));
        Adm a = new Adm(1L, "IN_WARD", 300L, T0, null, null, null, null);
        Doc outNote = new Doc(ids++, "TRANSFER_NOTE", "转出", "SUBMITTED", 100L, out.minusHours(1), out.minusHours(1), out.minusHours(1), transferType("OUT"));
        List<Item> r = EmrQcService.evaluate(a, List.of(outNote), stays, List.of(), RULES, in.plusHours(25), 4);
        assertThat(find(r, "T_TRANSFER_OUT").state()).isEqualTo("DONE");
        assertThat(find(r, "T_TRANSFER_IN").state()).isEqualTo("OVERDUE");
        assertThat(find(r, "T_TRANSFER_IN").anchorAt()).isEqualTo(in);
        // 外科写的转入记录才算（内科的转入类型不算）
        Doc inNote = new Doc(ids++, "TRANSFER_NOTE", "转入", "SUBMITTED", 300L, in.plusHours(3), in.plusHours(3), in.plusHours(3), transferType("IN"));
        assertThat(find(EmrQcService.evaluate(a, List.of(outNote, inNote), stays, List.of(), RULES, in.plusHours(25), 4), "T_TRANSFER_IN").state())
                .isEqualTo("DONE");
        // 转科医嘱已生效未转出：提示转出前完成
        Adm planned = new Adm(1L, "IN_WARD", 100L, T0, null, null, 300L, null);
        Item p = find(EmrQcService.evaluate(planned, List.of(), List.of(new Stay(100L, T0, null, "WARD_IN")), List.of(), RULES, T0.plusHours(3), 4),
                "T_TRANSFER_OUT");
        assertThat(p.state()).isEqualTo("SOON");
        assertThat(p.deadline()).isNull();
    }

    @Test
    void fieldRules() {
        var v = Map.of("CHIEF_COMPLAINT", new StructuredExtractor.Value("反复咳嗽咳痰十年，加重伴气促发热三天，夜间不能平卧", null, "text"),
                "PHYSICAL_EXAM", new StructuredExtractor.Value("  ", null, "text"));
        Doc d = doc("ADMISSION_RECORD", T0.plusHours(3), T0.plusHours(3), v);
        List<Item> r = EmrQcService.evaluate(inWard(), List.of(d), List.of(), List.of(), RULES, T0.plusHours(4), 4);
        Item cc = find(r, "F_CC_LEN");
        assertThat(cc.state()).isEqualTo("DEFECT");
        assertThat(cc.length()).isGreaterThan(20);
        assertThat(find(r, "F_ADM_PE").length()).isZero();
        // 草稿（从未提交）不查内容
        Doc draft = doc("ADMISSION_RECORD", T0.plusHours(3), null, v);
        assertThat(find(EmrQcService.evaluate(inWard(), List.of(draft), List.of(), List.of(), RULES, T0.plusHours(4), 4), "F_CC_LEN")).isNull();
        assertThat(EmrQcService.summarize(r).defect()).isEqualTo(2);
    }
}

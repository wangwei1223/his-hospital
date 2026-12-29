package com.his.sim.exam;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.his.common.exception.BizException;
import com.his.ext.ExtProperties;
import com.his.ext.ExtSystem;
import com.his.ext.exam.ExamInbound;
import com.his.ext.exam.Hl7;
import com.his.sim.SimSettings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * LIS / PACS 模拟服务（EXM-02）：接收 HIS 的申请（ORM^O01）与撤销、按申请号查询；
 * 按参数延时自动签收（检查完成）、自动出报告（异常、危急比例可配），并以 HL7 消息回推 HIS，失败自动重推。
 * 控制台可手动签收、出报告（正常 / 异常 / 危急）、拒收标本、撤销执行。
 */
@Slf4j
@Component
public class ExamSimEngine {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyMMdd");
    private static final Set<String> PUSHABLE = Set.of(SimExamOrder.RECEIVED, SimExamOrder.REJECTED, SimExamOrder.REVOKED, SimExamOrder.REPORTED);
    private static final int MAX_PUSH = 30;

    private final SimExamOrder.SimExamOrderMapper mapper;
    private final ExamResultGenerator gen;
    private final SimSettings settings;
    private final ExtProperties props;
    private final ExamInbound inbound;
    private final JsonMapper json;
    private final TransactionTemplate tx;

    public ExamSimEngine(SimExamOrder.SimExamOrderMapper mapper, ExamResultGenerator gen, SimSettings settings, ExtProperties props,
                         @Lazy ExamInbound inbound, JsonMapper json, PlatformTransactionManager tm) {
        this.mapper = mapper; this.gen = gen; this.settings = settings; this.props = props; this.inbound = inbound; this.json = json;
        this.tx = new TransactionTemplate(tm);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    static final class Fail extends RuntimeException {
        Fail(String msg) { super(msg, null, false, false); }
    }

    // ------------------------------------------------------------------ 接收 HIS 报文

    public String handle(ExtSystem sys, String code, String body) {
        Hl7.Msg m;
        try { m = Hl7.parse(body); } catch (RuntimeException e) { return ack(sys, "", "AR", "报文格式错误"); }
        try {
            if ("QRY^R02".equals(m.type())) return query(sys, m);
            if (!"ORM^O01".equals(m.type())) return ack(sys, m.controlId(), "AR", "不支持的消息类型：" + m.type());
            Hl7.Parsed orc = m.first("ORC");
            if (orc == null) throw new Fail("缺少 ORC 段");
            SimExamOrder o = tx.execute(s -> switch (orc.get(1)) {
                case "NW" -> upsert(sys, m, orc);
                case "CA" -> cancel(sys, orc);
                default -> throw new Fail("不支持的医嘱控制码：" + orc.get(1));
            });
            Hl7.Builder b = Hl7.message(sys.name(), "", "HIS", "", "ORR^O02", "R" + System.nanoTime());
            b.seg("MSA").set(1, "AA").text(2, m.controlId());
            b.seg("ORC").set(1, "NW".equals(orc.get(1)) ? "OK" : "CR").text(2, orc.get(2)).text(3, o == null ? "" : o.getFillerNo());
            return b.build();
        } catch (Fail f) {
            return ack(sys, m.controlId(), "AE", f.getMessage());
        }
    }

    public String errorResponse(ExtSystem sys, String body, String code, String message) {
        String ctrl = "";
        try { ctrl = Hl7.parse(body).controlId(); } catch (RuntimeException ignored) { }
        return ack(sys, ctrl, "AE", code + " " + message);
    }

    private String ack(ExtSystem sys, String ctrl, String code, String text) {
        return Hl7.ack(sys.name(), "HIS", ctrl, code, text, "O01");
    }

    private SimExamOrder upsert(ExtSystem sys, Hl7.Msg m, Hl7.Parsed orc) {
        String placer = orc.get(2);
        if (placer.isBlank()) throw new Fail("申请号为空");
        List<Hl7.Parsed> obrs = m.all("OBR");
        if (obrs.isEmpty()) throw new Fail("缺少检查检验项目（OBR）");
        Hl7.Parsed spm = m.first("SPM"), pid = m.first("PID"), pv1 = m.first("PV1");
        String barcode = spm == null ? null : spm.get(2);
        if (sys == ExtSystem.LIS && (barcode == null || barcode.isBlank())) throw new Fail("检验申请缺少标本条码");
        ArrayNode items = json.createArrayNode();
        for (Hl7.Parsed obr : obrs) items.add(json.createObjectNode().put("code", obr.comp(4, 1)).put("name", obr.comp(4, 2)));
        SimExamOrder o = byPlacer(sys, placer);
        if (o != null && !Set.of(SimExamOrder.NEW, SimExamOrder.CANCELLED, SimExamOrder.REJECTED).contains(o.getStatus())) return o;
        boolean fresh = o == null;
        if (fresh) {
            o = new SimExamOrder();
            o.setSystemCode(sys.name());
            o.setPlacerNo(placer);
            String prefix = (sys == ExtSystem.LIS ? "L" : "P") + LocalDateTime.now().format(DAY);
            o.setFillerNo(prefix + String.format("%04d", mapper.countByPrefix(prefix) + 1));
            o.setPushAttempts(0);
        }
        o.setBarcode(barcode);
        if (pid != null) {
            o.setPatientNo(pid.comp(3, 1));
            o.setPatientName(pid.get(5));
            o.setBirthDate(pid.get(7));
            o.setSex(pid.get(8));
        }
        o.setDeptName(pv1 == null ? null : pv1.comp(3, 9));
        o.setDoctorName(orc.comp(12, 2));
        o.setSpecimen(spm == null ? null : spm.comp(4, 1));
        o.setItemsJson(json.writeValueAsString(items));
        o.setStatus(SimExamOrder.NEW);
        o.setStatusNote(null);
        o.setPushedStatus(SimExamOrder.NEW);
        o.setPushAttempts(0);
        o.setReportJson(null);
        o.setReceivedAt(null);
        o.setReportedAt(null);
        int delay = settings.integer(sys, sys == ExtSystem.LIS ? "autoReceiveSeconds" : "autoExamSeconds");
        o.setDueAt(delay > 0 ? LocalDateTime.now().plusSeconds(delay) : null);
        if (fresh) mapper.insert(o); else mapper.updateById(o);
        return o;
    }

    private SimExamOrder cancel(ExtSystem sys, Hl7.Parsed orc) {
        SimExamOrder o = byPlacer(sys, orc.get(2));
        if (o == null) return null;
        switch (o.getStatus()) {
            case SimExamOrder.NEW, SimExamOrder.REJECTED -> {
                o.setStatus(SimExamOrder.CANCELLED);
                o.setPushedStatus(SimExamOrder.CANCELLED);
                o.setStatusNote(orc.comp(16, 2));
                o.setDueAt(null);
                mapper.updateById(o);
            }
            case SimExamOrder.RECEIVED, SimExamOrder.REPORTED -> throw new Fail("已执行，不能撤销，请先撤销执行");
            default -> { }
        }
        return o;
    }

    private String query(ExtSystem sys, Hl7.Msg m) {
        Hl7.Parsed qrd = m.first("QRD");
        SimExamOrder o = qrd == null ? null : byPlacer(sys, qrd.get(8));
        if (o == null) return ack(sys, m.controlId(), "AE", "申请不存在");
        if (!PUSHABLE.contains(o.getStatus())) {
            Hl7.Builder b = Hl7.message(sys.name(), "", "HIS", "", "ORR^O02", "Q" + System.nanoTime());
            b.seg("MSA").set(1, "AA").text(2, m.controlId());
            b.seg("ORC").set(1, "OK").text(2, o.getPlacerNo()).text(3, o.getFillerNo()).set(5, SimExamOrder.CANCELLED.equals(o.getStatus()) ? "CA" : "SC");
            return b.build();
        }
        return message(o, m.controlId());
    }

    private SimExamOrder byPlacer(ExtSystem sys, String placer) {
        return mapper.selectOne(new LambdaQueryWrapper<SimExamOrder>().eq(SimExamOrder::getSystemCode, sys.name()).eq(SimExamOrder::getPlacerNo, placer));
    }

    // ------------------------------------------------------------------ 回推 HIS 的消息

    /** 当前状态对应的消息；queryCtrl 非空时作为查询应答（带 MSA）。 */
    String message(SimExamOrder o, String queryCtrl) {
        ExtSystem sys = ExtSystem.valueOf(o.getSystemCode());
        boolean report = SimExamOrder.REPORTED.equals(o.getStatus());
        Hl7.Builder b = Hl7.message(sys.name(), sys == ExtSystem.LIS ? "LAB" : "RAD", "HIS", "", report ? "ORU^R01" : "ORM^O01",
                "S" + System.nanoTime());
        if (queryCtrl != null) b.seg("MSA").set(1, "AA").text(2, queryCtrl);
        b.seg("PID").set(1, "1").comp(3, o.getPatientNo(), "", "", "HIS", "MR").text(5, o.getPatientName()).set(7, o.getBirthDate()).set(8, o.getSex());
        switch (o.getStatus()) {
            case SimExamOrder.RECEIVED -> b.seg("ORC").set(1, "SC").text(2, o.getPlacerNo()).text(3, o.getFillerNo()).set(5, "IP").set(9, Hl7.ts(o.getReceivedAt()));
            case SimExamOrder.REJECTED -> b.seg("ORC").set(1, "SC").text(2, o.getPlacerNo()).text(3, o.getFillerNo()).set(5, "RJ")
                    .set(9, Hl7.ts(o.getUpdatedAt())).comp(16, "", o.getStatusNote());
            case SimExamOrder.REVOKED -> b.seg("ORC").set(1, "OC").text(2, o.getPlacerNo()).text(3, o.getFillerNo()).set(5, "CA")
                    .set(9, Hl7.ts(o.getUpdatedAt())).comp(16, "", o.getStatusNote());
            case SimExamOrder.REPORTED -> reportSegments(b, o);
            default -> throw new IllegalStateException(o.getStatus());
        }
        return b.build();
    }

    private void reportSegments(Hl7.Builder b, SimExamOrder o) {
        JsonNode r = json.readTree(o.getReportJson());
        b.seg("ORC").set(1, "RE").text(2, o.getPlacerNo()).text(3, o.getFillerNo()).set(5, "CM").set(9, Hl7.ts(o.getReportedAt()));
        String status = r.path("revision").asInt(1) > 1 ? "C" : "F";
        int obr = 1, obx = 1;
        boolean textDone = false;
        for (JsonNode it : json.readTree(o.getItemsJson())) {
            String code = it.path("code").asString();
            b.seg("OBR").set(1, String.valueOf(obr++)).text(2, o.getPlacerNo()).text(3, o.getFillerNo()).comp(4, code, it.path("name").asString(), "HIS")
                    .text(20, r.path("reportNo").asString()).set(22, Hl7.ts(o.getReportedAt())).set(25, status)
                    .comp(32, "", r.path("reporter").asString()).comp(33, "", r.path("verifier").asString());
            if ("TEXT".equals(r.path("kind").asString())) {
                if (textDone) continue;
                textDone = true;
                b.seg("OBX").set(1, String.valueOf(obx++)).set(2, "TX").comp(3, "FINDINGS", "检查所见").text(5, r.path("findings").asString()).set(11, status);
                b.seg("OBX").set(1, String.valueOf(obx++)).set(2, "TX").comp(3, "IMPRESSION", "诊断意见").text(5, r.path("impression").asString())
                        .set(8, r.path("flag").asString("")).set(11, status);
                if (r.has("images")) b.seg("OBX").set(1, String.valueOf(obx++)).set(2, "NM").comp(3, "IMGCNT", "图像数").set(5, r.path("images").asString()).set(11, status);
                continue;
            }
            for (JsonNode x : r.path("results")) {
                if (!code.equals(x.path("itemCode").asString())) continue;
                boolean numeric = x.path("value").asString().matches("-?\\d+(\\.\\d+)?");
                b.seg("OBX").set(1, String.valueOf(obx++)).set(2, numeric ? "NM" : "ST")
                        .comp(3, x.path("code").asString(), x.path("name").asString(), "LIS", "", x.path("nameEn").asString(""))
                        .text(5, x.path("value").asString()).text(6, x.path("unit").asString("")).text(7, x.path("refRange").asString(""))
                        .set(8, x.path("flag").asString("")).set(11, status);
            }
        }
    }

    // ------------------------------------------------------------------ 定时：自动签收、出报告、回推

    @Scheduled(initialDelay = 20_000, fixedDelay = 2_000)
    public void tick() {
        for (ExtSystem sys : List.of(ExtSystem.LIS, ExtSystem.PACS)) {
            if (!props.isSim(sys)) continue;
            try {
                advanceDue(sys);
                pushPending(sys);
            } catch (RuntimeException e) {
                log.warn("{} 模拟服务定时任务失败：{}", sys, e.getMessage());
            }
        }
    }

    private void advanceDue(ExtSystem sys) {
        List<SimExamOrder> due = mapper.selectList(new LambdaQueryWrapper<SimExamOrder>().eq(SimExamOrder::getSystemCode, sys.name())
                .in(SimExamOrder::getStatus, SimExamOrder.NEW, SimExamOrder.RECEIVED).le(SimExamOrder::getDueAt, LocalDateTime.now())
                .last("LIMIT 50"));
        for (SimExamOrder d : due) {
            tx.executeWithoutResult(s -> {
                SimExamOrder o = mapper.selectById(d.getId());
                if (o == null || o.getDueAt() == null || o.getDueAt().isAfter(LocalDateTime.now())) return;
                if (SimExamOrder.NEW.equals(o.getStatus())) receive(o);
                else if (SimExamOrder.RECEIVED.equals(o.getStatus())) report(o, randomMode(sys));
            });
        }
    }

    private void pushPending(ExtSystem sys) {
        List<SimExamOrder> list = mapper.selectList(new LambdaQueryWrapper<SimExamOrder>().eq(SimExamOrder::getSystemCode, sys.name())
                .in(SimExamOrder::getStatus, PUSHABLE).lt(SimExamOrder::getPushAttempts, MAX_PUSH)
                .apply("(pushed_status IS NULL OR pushed_status <> status)").orderByAsc(SimExamOrder::getUpdatedAt).last("LIMIT 50"));
        LocalDateTime now = LocalDateTime.now();
        for (SimExamOrder o : list) {
            if (o.getStatus().equals(o.getPushedStatus())) continue;
            // 失败后退避：第 n 次失败后至少等 n×3 秒
            if (o.getPushAttempts() > 0 && o.getUpdatedAt() != null && o.getUpdatedAt().plusSeconds(3L * o.getPushAttempts()).isAfter(now)) continue;
            push(o.getId());
        }
    }

    /** 把当前状态通知 HIS；HIS 应答 AA 才算送达。 */
    void push(Long id) {
        SimExamOrder o = mapper.selectById(id);
        if (o == null || !PUSHABLE.contains(o.getStatus()) || o.getStatus().equals(o.getPushedStatus())) return;
        String sent = o.getStatus();
        boolean ok;
        try {
            Hl7.Parsed msa = Hl7.parse(inbound.handle(ExtSystem.valueOf(o.getSystemCode()), message(o, null))).first("MSA");
            ok = msa != null && "AA".equals(msa.get(1));
        } catch (RuntimeException e) {
            log.warn("回推 HIS 失败 {}：{}", o.getPlacerNo(), e.getMessage());
            ok = false;
        }
        boolean delivered = ok;
        tx.executeWithoutResult(s -> {
            SimExamOrder cur = mapper.selectById(id);
            if (cur == null) return;
            if (delivered) {
                if (sent.equals(cur.getStatus())) { cur.setPushedStatus(sent); cur.setPushAttempts(0); }
            } else {
                cur.setPushAttempts(cur.getPushAttempts() + 1);
            }
            mapper.updateById(cur);
        });
    }

    private String randomMode(ExtSystem sys) {
        int r = ThreadLocalRandom.current().nextInt(100);
        int crit = settings.integer(sys, "criticalRate"), abn = settings.integer(sys, "abnormalRate");
        return r < crit ? ExamResultGenerator.CRITICAL : r < crit + abn ? ExamResultGenerator.ABNORMAL : ExamResultGenerator.NORMAL;
    }

    private void receive(SimExamOrder o) {
        ExtSystem sys = ExtSystem.valueOf(o.getSystemCode());
        o.setStatus(SimExamOrder.RECEIVED);
        o.setReceivedAt(LocalDateTime.now());
        o.setStatusNote(null);
        int delay = settings.integer(sys, "autoReportSeconds");
        o.setDueAt(delay > 0 ? LocalDateTime.now().plusSeconds(delay) : null);
        o.setPushAttempts(0);
        mapper.updateById(o);
    }

    private void report(SimExamOrder o, String mode) {
        ExtSystem sys = ExtSystem.valueOf(o.getSystemCode());
        List<ExamResultGenerator.Item> items = new ArrayList<>();
        for (JsonNode it : json.readTree(o.getItemsJson())) items.add(new ExamResultGenerator.Item(it.path("code").asString(), it.path("name").asString()));
        int revision = SimExamOrder.REPORTED.equals(o.getStatus()) && o.getReportJson() != null
                ? json.readTree(o.getReportJson()).path("revision").asInt(1) + 1 : 1;
        ObjectNode r = json.createObjectNode().put("revision", revision).put("mode", mode);
        boolean lab = sys == ExtSystem.LIS && items.stream().anyMatch(i -> gen.hasPanel(i.code()));
        if (lab) {
            r.put("kind", "RESULT").put("reportNo", "R" + o.getFillerNo()).put("reporter", "程立").put("verifier", "欧阳琪");
            r.set("results", json.valueToTree(gen.lab(items, mode, "F".equals(o.getSex()))));
        } else {
            ExamResultGenerator.Text t = gen.text(items, mode);
            r.put("kind", "TEXT").put("reportNo", o.getFillerNo() + "-R").put("reporter", t.reporter()).put("verifier", t.verifier())
                    .put("findings", t.findings()).put("impression", t.impression()).put("flag", t.flag() == null ? "" : t.flag());
            if (sys == ExtSystem.PACS) r.put("images", images(items));
        }
        if (o.getReceivedAt() == null) o.setReceivedAt(LocalDateTime.now());
        o.setStatus(SimExamOrder.REPORTED);
        o.setReportedAt(LocalDateTime.now());
        o.setReportJson(json.writeValueAsString(r));
        o.setDueAt(null);
        o.setPushedStatus(null);
        o.setPushAttempts(0);
        mapper.updateById(o);
    }

    private static int images(List<ExamResultGenerator.Item> items) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        String n = items.getFirst().name();
        if (n.contains("CT") || n.contains("磁共振")) return 150 + rnd.nextInt(250);
        if (n.contains("X线")) return 1 + rnd.nextInt(2);
        return 6 + rnd.nextInt(24);
    }

    // ------------------------------------------------------------------ 控制台

    public List<SimExamOrder> list(ExtSystem sys, int limit) {
        return mapper.selectPage(new Page<>(1, limit, false), new LambdaQueryWrapper<SimExamOrder>().eq(SimExamOrder::getSystemCode, sys.name())
                .orderByDesc(SimExamOrder::getCreatedAt)).getRecords();
    }

    public SimExamOrder get(Long id) {
        SimExamOrder o = mapper.selectById(id);
        if (o == null) throw BizException.notFound("simOrder");
        return o;
    }

    /** 控制台操作：RECEIVE 签收·检查完成 / REPORT 出报告（mode）/ REJECT 拒收标本 / REVOKE 撤销执行。完成后立即回推 HIS。 */
    public SimExamOrder act(Long id, String action, String mode, String reason) {
        tx.executeWithoutResult(s -> {
            SimExamOrder o = get(id);
            String st = o.getStatus();
            switch (action) {
                case "RECEIVE" -> {
                    if (!SimExamOrder.NEW.equals(st)) throw new BizException("sim.exam.badStatus");
                    receive(o);
                }
                case "REPORT" -> {
                    if (!Set.of(SimExamOrder.NEW, SimExamOrder.RECEIVED, SimExamOrder.REPORTED).contains(st)) throw new BizException("sim.exam.badStatus");
                    if (mode == null || !Set.of(ExamResultGenerator.NORMAL, ExamResultGenerator.ABNORMAL, ExamResultGenerator.CRITICAL).contains(mode))
                        throw new BizException("error.validation", "mode");
                    report(o, mode);
                }
                case "REJECT" -> {
                    if (!"LIS".equals(o.getSystemCode()) || !Set.of(SimExamOrder.NEW, SimExamOrder.RECEIVED).contains(st))
                        throw new BizException("sim.exam.badStatus");
                    note(o, SimExamOrder.REJECTED, reason);
                }
                case "REVOKE" -> {
                    if (!Set.of(SimExamOrder.RECEIVED, SimExamOrder.REPORTED).contains(st)) throw new BizException("sim.exam.badStatus");
                    note(o, SimExamOrder.REVOKED, reason);
                }
                default -> throw new BizException("error.validation", "action");
            }
        });
        push(id);
        return get(id);
    }

    private void note(SimExamOrder o, String status, String reason) {
        if (reason == null || reason.isBlank()) throw new BizException("error.validation", "reason");
        o.setStatus(status);
        o.setStatusNote(reason.trim().length() > 200 ? reason.trim().substring(0, 200) : reason.trim());
        o.setDueAt(null);
        o.setPushAttempts(0);
        mapper.updateById(o);
    }
}

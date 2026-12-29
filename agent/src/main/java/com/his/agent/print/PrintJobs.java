package com.his.agent.print;

import com.his.agent.AgentConfig;
import com.his.agent.AgentPaths;
import com.his.agent.http.ApiError;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * 打印任务：确定打印机（请求指定 → 单据类型映射 → 默认打印机）→ HTML 转 PDF → 发送打印。
 * 任务串行执行（打印机本身也是串行的，且避免多个浏览器进程同时启动拖慢电脑）。
 * 日志只记单据类型、打印机、页数，不记打印内容（含患者信息）。
 */
public class PrintJobs {
    private static final Logger LOG = Logger.getLogger(PrintJobs.class.getName());
    static final int MAX_HTML = 8 * 1024 * 1024;

    public record PrintRequest(String bizType, String title, String html, Integer copies, String printer) {}
    public record PrintResult(String printer, int pages, long ms, String file) {}

    private final AgentConfig config;
    private final PdfPrinter printer;
    private final ChromePdf chrome;

    public PrintJobs(AgentConfig config, PdfPrinter printer, ChromePdf chrome) {
        this.config = config; this.printer = printer; this.chrome = chrome;
    }

    /** 该单据类型会用哪台打印机；null 表示本机未配置静默打印。 */
    public String resolvePrinter(String bizType, String requested) {
        if (requested != null && !requested.isBlank()) return requested;
        String mapped = bizType == null ? null : config.printerMap.get(bizType);
        if (mapped != null && !mapped.isBlank()) return mapped;
        return config.defaultPrinter == null || config.defaultPrinter.isBlank() ? null : config.defaultPrinter;
    }

    public synchronized PrintResult print(PrintRequest r) throws IOException, InterruptedException {
        if (r.html() == null || r.html().isBlank()) throw new ApiError(400, "BAD_REQUEST", "打印内容为空");
        if (r.html().length() > MAX_HTML) throw new ApiError(413, "TOO_LARGE", "打印内容过大");
        if (chrome == null) throw new ApiError(409, "NO_BROWSER", "本机未找到 Chrome 或 Edge，无法静默打印");
        String target = resolvePrinter(r.bizType(), r.printer());
        if (target == null) throw new ApiError(409, "NO_PRINTER", "本机未给该单据配置打印机");
        if (!printer.exists(target)) throw new ApiError(409, "PRINTER_NOT_FOUND", "找不到打印机：" + target);
        long t0 = System.nanoTime();
        Path work = Files.createTempDirectory("his-print-");
        try {
            Path pdf = chrome.render(r.html(), work);
            PdfPrinter.Printed p = printer.print(pdf, target, r.copies() == null ? 1 : r.copies(), r.title(), AgentPaths.prints());
            long ms = (System.nanoTime() - t0) / 1_000_000;
            LOG.info("Printed " + r.bizType() + " on " + target + ", pages=" + p.pages() + ", " + ms + "ms");
            return new PrintResult(target, p.pages(), ms, p.file());
        } finally {
            deleteTree(work);
        }
    }

    private static void deleteTree(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(f -> { try { Files.deleteIfExists(f); } catch (IOException ignored) { /* 临时文件 */ } });
        } catch (IOException ignored) {
            // 临时目录清理失败不影响打印
        }
    }
}

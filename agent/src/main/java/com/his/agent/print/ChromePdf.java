package com.his.agent.print;

import com.his.agent.http.ApiError;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用本机 Chrome / Edge 无头模式把打印 HTML 转成 PDF：与浏览器预览同一个排版引擎，打出来和预览一致；
 * 纸张尺寸来自 HTML 中的 @page。Windows 10/11 自带 Edge，无需另装。
 * <p>打印内容来自 HIS 页面，但仍按不可信处理：注入 CSP 禁止脚本和一切网络请求，并把域名解析全部指向无效地址。
 */
public class ChromePdf {
    private static final Logger LOG = Logger.getLogger(ChromePdf.class.getName());
    static final String CSP = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:\">";
    private static final Pattern HEAD = Pattern.compile("<head(\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    private static final long TIMEOUT_SECONDS = 30;

    private final Path browser;

    public ChromePdf(Path browser) { this.browser = browser; }

    public Path browser() { return browser; }

    /** 查找浏览器：配置的路径优先，其次 Edge、Chrome、Chromium 的常见安装位置。 */
    public static Optional<Path> locate(String configured) {
        List<String> c = new ArrayList<>();
        if (configured != null && !configured.isBlank()) c.add(configured);
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            for (String env : List.of("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA")) {
                String base = System.getenv(env);
                if (base == null) continue;
                c.add(base + "\\Microsoft\\Edge\\Application\\msedge.exe");
                c.add(base + "\\Google\\Chrome\\Application\\chrome.exe");
            }
        } else if (os.contains("mac")) {
            c.add("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");
            c.add("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge");
            c.add("/Applications/Chromium.app/Contents/MacOS/Chromium");
        } else {
            c.addAll(List.of("/usr/bin/google-chrome", "/usr/bin/microsoft-edge", "/usr/bin/chromium", "/usr/bin/chromium-browser"));
        }
        return c.stream().map(Path::of).filter(Files::isExecutable).findFirst();
    }

    /** 在 &lt;head&gt; 开头插入 CSP（没有 head 时加在最前面）。 */
    static String harden(String html) {
        Matcher m = HEAD.matcher(html);
        if (m.find()) return html.substring(0, m.end()) + CSP + html.substring(m.end());
        return "<head>" + CSP + "</head>" + html;
    }

    /** 渲染为 PDF，返回的文件位于 workDir 内（调用方负责清理 workDir）。 */
    public Path render(String html, Path workDir) throws IOException, InterruptedException {
        Path page = workDir.resolve("print.html");
        Path pdf = workDir.resolve("print.pdf");
        Files.writeString(page, harden(html), StandardCharsets.UTF_8);
        List<String> cmd = List.of(browser.toString(),
                "--headless", "--disable-gpu", "--no-first-run", "--no-default-browser-check", "--disable-extensions",
                "--disable-sync", "--disable-background-networking", "--disable-component-update",
                "--host-resolver-rules=MAP * ~NOTFOUND",
                "--no-pdf-header-footer", "--print-to-pdf-no-header",
                "--user-data-dir=" + workDir.resolve("profile"),
                "--print-to-pdf=" + pdf,
                page.toUri().toString());
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
            throw new ApiError(504, "RENDER_TIMEOUT", "生成打印文件超时");
        }
        // 浏览器偶尔在退出码非 0 时也已写出文件；以文件为准
        if (!Files.exists(pdf) || Files.size(pdf) == 0) {
            LOG.warning("Browser exit code " + p.exitValue() + ", no PDF produced");
            throw new ApiError(500, "RENDER_FAILED", "生成打印文件失败");
        }
        return pdf;
    }
}

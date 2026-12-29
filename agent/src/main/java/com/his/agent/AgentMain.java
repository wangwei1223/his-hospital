package com.his.agent;

import com.his.agent.device.CardReader;
import com.his.agent.device.ScanHub;
import com.his.agent.device.SimCardReader;
import com.his.agent.http.ApiError;
import com.his.agent.http.HttpApi;
import com.his.agent.print.ChromePdf;
import com.his.agent.print.PdfPrinter;
import com.his.agent.print.PrintJobs;

import java.io.IOException;
import java.io.InputStream;
import java.net.BindException;
import java.nio.file.Files;
import java.util.*;
import java.util.logging.FileHandler;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/**
 * HIS 本地助手（INT-05）：安装在工作站上，浏览器通过 http://127.0.0.1:18620 调用，完成静默打印、读卡、扫码。
 * 参数：--no-tray 不显示托盘图标；--port N 覆盖端口（测试用）。
 */
public final class AgentMain {
    private static final Logger LOG = Logger.getLogger(AgentMain.class.getName());

    public record Info(String name, String version, String os, int port, String browser, String cardReader,
                       List<String> capabilities, int printers, String home) {}

    public record ConfigView(String defaultPrinter, Map<String, String> printerMap, List<String> allowedOrigins, String cardReader) {}

    public record ConfigForm(String defaultPrinter, Map<String, String> printerMap) {}

    public record ScanForm(String code) {}

    private AgentMain() {}

    public static String version() {
        try (InputStream in = AgentMain.class.getResourceAsStream("/agent.properties")) {
            Properties p = new Properties();
            if (in != null) p.load(in);
            return p.getProperty("version", "dev");
        } catch (IOException e) {
            return "dev";
        }
    }

    public static void main(String[] args) throws Exception {
        List<String> a = List.of(args);
        System.setProperty("apple.awt.UIElement", "true");   // macOS：不显示 Dock 图标
        Files.createDirectories(AgentPaths.logs());
        FileHandler fh = new FileHandler(AgentPaths.logs().resolve("agent-%g.log").toString(), 2 * 1024 * 1024, 5, true);
        fh.setFormatter(new SimpleFormatter());
        Logger.getLogger("com.his.agent").addHandler(fh);

        AgentConfig config = AgentConfig.load(AgentPaths.config());
        int pi = a.indexOf("--port");
        if (pi >= 0 && pi + 1 < a.size()) config.port = Integer.parseInt(a.get(pi + 1));
        if (!Files.exists(AgentPaths.config())) config.save(AgentPaths.config());

        HttpApi api;
        try {
            api = start(config);
        } catch (BindException e) {
            System.err.println("端口 " + config.port + " 已被占用：本地助手可能已在运行。");
            System.exit(2);
            return;
        }
        LOG.info("HIS agent " + version() + " listening on 127.0.0.1:" + config.port + ", allowed origins " + config.allowedOrigins);
        System.out.println("HIS 本地助手已启动：http://127.0.0.1:" + config.port + "  配置目录：" + AgentPaths.home());
        if (!a.contains("--no-tray")) Tray.install(config, api::stop);
    }

    /** 组装并启动服务（测试也用这里）。 */
    public static HttpApi start(AgentConfig config) throws IOException {
        PdfPrinter printer = new PdfPrinter();
        ChromePdf chrome = ChromePdf.locate(config.browserPath).map(ChromePdf::new).orElse(null);
        PrintJobs jobs = new PrintJobs(config, printer, chrome);
        CardReader reader = switch (config.cardReader == null ? "SIM" : config.cardReader) {
            case "SIM" -> new SimCardReader();
            default -> null;
        };
        ScanHub scans = new ScanHub();
        HttpApi api = new HttpApi(config);
        api.route("GET", "/api/info", r -> new Info("HIS Local Agent", version(), System.getProperty("os.name"), config.port,
                        chrome == null ? null : chrome.browser().toString(), reader == null ? null : reader.name(),
                        capabilities(chrome, reader), printer.list().size(), AgentPaths.home().toString()))
           .route("GET", "/api/printers", r -> printer.list())
           .route("GET", "/api/config", r -> view(config))
           .route("PUT", "/api/config", r -> {
               ConfigForm f = r.json(ConfigForm.class);
               Map<String, String> map = new LinkedHashMap<>();
               if (f.printerMap() != null) f.printerMap().forEach((k, v) -> {
                   if (k == null || !k.matches("[A-Z0-9_]{1,40}")) throw new ApiError(400, "BAD_REQUEST", "单据类型不正确：" + k);
                   if (v != null && !v.isBlank()) {
                       if (!printer.exists(v)) throw new ApiError(400, "PRINTER_NOT_FOUND", "找不到打印机：" + v);
                       map.put(k, v);
                   }
               });
               String def = f.defaultPrinter() == null || f.defaultPrinter().isBlank() ? null : f.defaultPrinter();
               if (def != null && !printer.exists(def)) throw new ApiError(400, "PRINTER_NOT_FOUND", "找不到打印机：" + def);
               synchronized (config) {
                   config.defaultPrinter = def;
                   config.printerMap = map;
                   config.save(AgentPaths.config());
               }
               LOG.info("Printer settings updated");
               return view(config);
           })
           .route("POST", "/api/print", r -> jobs.print(r.json(PrintJobs.PrintRequest.class)))
           .route("POST", "/api/card/id", r -> {
               if (reader == null) throw new ApiError(409, "NO_READER", "未配置读卡器驱动：" + config.cardReader);
               CardReader.IdCard c = reader.readIdCard();
               LOG.info("ID card read");   // 不记录卡内信息
               return c;
           })
           .route("POST", "/api/card/ss", r -> {
               if (reader == null) throw new ApiError(409, "NO_READER", "未配置读卡器驱动：" + config.cardReader);
               CardReader.SsCard c = reader.readSsCard();
               LOG.info("Social security card read");
               return c;
           })
           .route("POST", "/api/scan/simulate", r -> {
               // 模拟扫码只在模拟读卡模式下开放（演示、测试用）
               if (reader == null || !"SIM".equals(reader.name())) throw new ApiError(403, "SIM_ONLY", "仅模拟模式可用");
               String code = r.json(ScanForm.class).code();
               if (code == null || code.isBlank() || code.length() > 200) throw new ApiError(400, "BAD_REQUEST", "条码为空或过长");
               scans.publish(code.trim(), "SIM");
               return Map.of("subscribers", scans.subscribers());
           })
           .stream("/api/events", scans::serve);
        api.start();
        return api;
    }

    private static List<String> capabilities(ChromePdf chrome, CardReader reader) {
        List<String> c = new ArrayList<>();
        if (chrome != null) c.add("print");
        if (reader != null) { c.add("idcard"); c.add("sscard"); }
        c.add("scan");
        return c;
    }

    private static ConfigView view(AgentConfig c) {
        return new ConfigView(c.defaultPrinter, c.printerMap, c.allowedOrigins, c.cardReader);
    }
}

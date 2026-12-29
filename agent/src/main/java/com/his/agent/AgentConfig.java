package com.his.agent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;

/**
 * 本机配置（config.json）。allowedOrigins 是允许调用本地助手的 HIS 网页地址，只有这些网页能读卡、打印；
 * 部署时改成医院 HIS 的访问地址，也可用环境变量 HIS_AGENT_ORIGINS（逗号分隔）追加。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class AgentConfig {
    public int port = 18620;
    public List<String> allowedOrigins = new ArrayList<>(List.of("http://localhost:5173", "http://127.0.0.1:5173"));
    /** Chrome / Edge 可执行文件路径；空表示自动查找。 */
    public String browserPath;
    /** 未单独指定的单据用这台打印机；空表示不静默打印（回退到浏览器打印）。 */
    public String defaultPrinter;
    /** 单据类型（如 PATIENT_LABEL、PRESCRIPTION）→ 打印机名称。 */
    public Map<String, String> printerMap = new LinkedHashMap<>();
    /** 读卡器驱动：SIM 模拟。真实型号待定（SRS 待定事项）。 */
    public String cardReader = "SIM";

    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public static AgentConfig load(Path file) {
        AgentConfig c;
        try {
            c = Files.exists(file) ? JSON.readValue(file.toFile(), AgentConfig.class) : new AgentConfig();
        } catch (IOException e) {
            throw new IllegalStateException("配置文件格式错误：" + file + "：" + e.getMessage(), e);
        }
        String extra = System.getenv("HIS_AGENT_ORIGINS");
        if (extra != null) {
            for (String o : extra.split(",")) {
                String s = normalizeOrigin(o);
                if (!s.isEmpty() && !c.allowedOrigins.contains(s)) c.allowedOrigins.add(s);
            }
        }
        if (c.printerMap == null) c.printerMap = new LinkedHashMap<>();
        if (c.allowedOrigins == null) c.allowedOrigins = new ArrayList<>();
        c.allowedOrigins.replaceAll(AgentConfig::normalizeOrigin);
        return c;
    }

    /** 原子写入：先写临时文件再替换，避免断电留下半个文件。 */
    public synchronized void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        JSON.writeValue(tmp.toFile(), this);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    static String normalizeOrigin(String o) {
        String s = o == null ? "" : o.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.toLowerCase(Locale.ROOT);
    }
}

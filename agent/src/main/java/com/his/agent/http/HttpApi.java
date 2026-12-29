package com.his.agent.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.his.agent.AgentConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 本地 HTTP 服务：只监听 127.0.0.1。统一做访问控制、CORS（含 Chrome 私有网络访问预检）、JSON 收发与错误格式。
 * 应答格式与 HIS 后端一致：{code, message, data}，code=0 成功。
 */
public class HttpApi {
    private static final Logger LOG = Logger.getLogger(HttpApi.class.getName());
    /** 请求体上限：打印 HTML 含条码、图片，留足余量。 */
    static final int MAX_BODY = 10 * 1024 * 1024;
    public static final ObjectMapper JSON = new ObjectMapper().disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);

    @FunctionalInterface
    public interface Handler { Object handle(Request r) throws Exception; }

    /** 流式应答（SSE）：自己写响应，返回后连接关闭。 */
    @FunctionalInterface
    public interface StreamHandler { void handle(HttpExchange ex) throws IOException; }

    public record Request(String method, String path, Map<String, String> query, byte[] body) {
        public <T> T json(Class<T> type) {
            try { return JSON.readValue(body, type); }
            catch (IOException e) { throw new ApiError(400, "BAD_REQUEST", "请求格式错误"); }
        }
    }

    private final AgentConfig config;
    private final Map<String, Handler> routes = new LinkedHashMap<>();
    private final Map<String, StreamHandler> streams = new LinkedHashMap<>();
    private HttpServer server;

    public HttpApi(AgentConfig config) { this.config = config; }

    public HttpApi route(String method, String path, Handler h) { routes.put(method + " " + path, h); return this; }
    public HttpApi stream(String path, StreamHandler h) { streams.put("GET " + path, h); return this; }

    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), config.port), 50);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::dispatch);
        server.start();
    }

    public void stop() { if (server != null) server.stop(0); }

    public int port() { return server.getAddress().getPort(); }

    private void dispatch(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod();
            String origin = ex.getRequestHeaders().getFirst("Origin");
            Security.Verdict v = Security.check("OPTIONS".equals(method) ? "OPTIONS" : method, ex.getRequestHeaders().getFirst("Host"),
                    origin, ex.getRequestHeaders().getFirst("Content-Type"), config.port, config.allowedOrigins);
            if (!v.ok()) {
                if (!"BAD_HOST".equals(v.code())) LOG.warning("Rejected " + method + " " + ex.getRequestURI().getPath() + ": " + v.code() + " " + origin);
                write(ex, v.status(), envelope(v.status(), v.message(), null));
                return;
            }
            if (origin != null) cors(ex, origin);
            if ("OPTIONS".equals(method)) {
                ex.sendResponseHeaders(204, -1);
                return;
            }
            String key = method + " " + ex.getRequestURI().getPath();
            StreamHandler sh = streams.get(key);
            if (sh != null) { sh.handle(ex); return; }
            Handler h = routes.get(key);
            if (h == null) { write(ex, 404, envelope(404, "Not found", null)); return; }
            byte[] body = readBody(ex.getRequestBody());
            Object data = h.handle(new Request(method, ex.getRequestURI().getPath(), query(ex.getRequestURI().getRawQuery()), body));
            write(ex, 200, envelope(0, "OK", data));
        } catch (ApiError e) {
            write(ex, e.status, envelope(e.status, e.getMessage(), Map.of("errorCode", e.code)));
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Unhandled error", e);
            write(ex, 500, envelope(500, "本地助手内部错误：" + e.getClass().getSimpleName(), null));
        } finally {
            ex.close();
        }
    }

    private static void cors(HttpExchange ex, String origin) {
        var h = ex.getResponseHeaders();
        h.set("Access-Control-Allow-Origin", origin);
        h.set("Vary", "Origin");
        h.set("Access-Control-Allow-Methods", "GET, POST, PUT, OPTIONS");
        h.set("Access-Control-Allow-Headers", "Content-Type");
        h.set("Access-Control-Max-Age", "600");
        // Chrome 私有网络访问：内网 HIS 页面访问本机服务前的预检
        if ("true".equalsIgnoreCase(ex.getRequestHeaders().getFirst("Access-Control-Request-Private-Network")))
            h.set("Access-Control-Allow-Private-Network", "true");
    }

    private static byte[] readBody(InputStream in) throws IOException {
        byte[] b = in.readNBytes(MAX_BODY + 1);
        if (b.length > MAX_BODY) throw new ApiError(413, "TOO_LARGE", "请求内容过大");
        return b;
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return m;
        for (String kv : raw.split("&")) {
            int i = kv.indexOf('=');
            String k = java.net.URLDecoder.decode(i < 0 ? kv : kv.substring(0, i), StandardCharsets.UTF_8);
            String v = i < 0 ? "" : java.net.URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8);
            m.put(k, v);
        }
        return m;
    }

    private static Map<String, Object> envelope(int code, String message, Object data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("message", message);
        m.put("data", data);
        return m;
    }

    private static void write(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }
}

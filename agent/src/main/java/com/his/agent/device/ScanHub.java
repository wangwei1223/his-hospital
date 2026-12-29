package com.his.agent.device;

import com.his.agent.http.HttpApi;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 扫码事件推送（Server-Sent Events）。USB 键盘式扫码枪由浏览器直接识别，不经过本地助手；
 * 串口扫码枪、以后的其他设备事件通过这里推给已打开的 HIS 页面。
 */
public class ScanHub {
    private final Set<LinkedBlockingQueue<String>> subscribers = ConcurrentHashMap.newKeySet();

    public void publish(String code, String source) {
        String data;
        try { data = HttpApi.JSON.writeValueAsString(Map.of("code", code, "source", source)); }
        catch (IOException e) { throw new IllegalStateException(e); }
        subscribers.forEach(q -> q.offer("event: scan\ndata: " + data + "\n\n"));
    }

    public int subscribers() { return subscribers.size(); }

    /** 保持连接，推送事件；每 15 秒发心跳以发现已断开的页面。 */
    public void serve(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(200, 0);
        LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>(100);
        subscribers.add(q);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(": connected\n\n".getBytes(StandardCharsets.UTF_8));
            os.flush();
            while (true) {
                String msg = q.poll(15, TimeUnit.SECONDS);
                os.write((msg == null ? ": ping\n\n" : msg).getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            // 页面关闭，连接断开
        } finally {
            subscribers.remove(q);
        }
    }
}

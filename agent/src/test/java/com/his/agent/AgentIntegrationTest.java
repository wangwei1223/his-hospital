package com.his.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.his.agent.http.HttpApi;
import com.his.agent.print.ChromePdf;
import com.his.agent.print.PdfPrinter;
import org.junit.jupiter.api.*;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 启动真实的本地服务，按浏览器的方式调用。 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AgentIntegrationTest {
    private static final String HIS = "http://localhost:5173";
    private HttpApi api;
    private int port;
    private Path home;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    void start() throws IOException {
        home = Files.createTempDirectory("his-agent-test");
        System.setProperty("his.agent.home", home.toString());
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        AgentConfig c = new AgentConfig();
        c.port = port;
        c.allowedOrigins = List.of(HIS);
        c.printerMap.put("PATIENT_LABEL", PdfPrinter.VIRTUAL);
        api = AgentMain.start(c);
    }

    @AfterAll
    void stop() { api.stop(); }

    private HttpResponse<String> send(String method, String path, String origin, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (origin != null) b.header("Origin", origin);
        if (json != null) b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        else b.method(method, HttpRequest.BodyPublishers.noBody());
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode body(HttpResponse<String> r) throws IOException { return HttpApi.JSON.readTree(r.body()); }

    @Test
    void infoAndCorsForAllowedOrigin() throws Exception {
        var r = send("GET", "/api/info", HIS, null);
        assertEquals(200, r.statusCode());
        assertEquals(HIS, r.headers().firstValue("Access-Control-Allow-Origin").orElse(null));
        JsonNode d = body(r).path("data");
        assertEquals("SIM", d.path("cardReader").asText());
        assertTrue(d.path("capabilities").toString().contains("idcard"));
    }

    @Test
    void foreignOriginIsRejectedWithoutCorsHeaders() throws Exception {
        var r = send("POST", "/api/card/id", "http://evil.example", "{}");
        assertEquals(403, r.statusCode());
        assertTrue(r.headers().firstValue("Access-Control-Allow-Origin").isEmpty());
        assertFalse(r.body().contains("44030519"), "no card data leaked");
    }

    @Test
    void preflightAnswersPrivateNetworkAccess() throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/print"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", HIS).header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Private-Network", "true").build();
        var r = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(204, r.statusCode());
        assertEquals("true", r.headers().firstValue("Access-Control-Allow-Private-Network").orElse(null));
    }

    @Test
    void dnsRebindingHostIsRejected() throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.getOutputStream().write(("GET /api/info HTTP/1.1\r\nHost: evil.example:" + port + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String status = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII)).readLine();
            assertTrue(status.contains("403"), status);
        }
    }

    @Test
    void readsSimulatedCards() throws Exception {
        JsonNode id = body(send("POST", "/api/card/id", HIS, "{}")).path("data");
        assertEquals(18, id.path("idNo").asText().length());
        assertTrue(List.of("1", "2").contains(id.path("genderCode").asText()));
        JsonNode ss = body(send("POST", "/api/card/ss", HIS, "{}")).path("data");
        assertTrue(ss.path("cardSn").asText().startsWith("SIMCARD"));
    }

    @Test
    void printWithoutMappingReportsNoPrinter() throws Exception {
        var r = send("POST", "/api/print", HIS, "{\"bizType\":\"PRESCRIPTION\",\"html\":\"<p>x</p>\"}");
        assumeTrue(ChromePdf.locate(null).isPresent(), "no Chrome/Edge on this machine");
        assertEquals(409, r.statusCode());
        assertEquals("NO_PRINTER", body(r).path("data").path("errorCode").asText());
    }

    @Test
    void configRejectsUnknownPrinter() throws Exception {
        var r = send("PUT", "/api/config", HIS, "{\"defaultPrinter\":\"No Such Printer\",\"printerMap\":{}}");
        assertEquals(400, r.statusCode());
        var ok = send("PUT", "/api/config", HIS, "{\"defaultPrinter\":null,\"printerMap\":{\"PATIENT_LABEL\":\"HIS-PDF\"}}");
        assertEquals(200, ok.statusCode());
        assertTrue(Files.readString(home.resolve("config.json")).contains("HIS-PDF"));
    }

    @Test
    void silentPrintToVirtualPrinterKeepsPaperSize() throws Exception {
        assumeTrue(ChromePdf.locate(null).isPresent(), "no Chrome/Edge on this machine");
        String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><style>@page{size:50mm 30mm;margin:0}body{margin:0}"
                + ".page{width:50mm;height:30mm;page-break-after:always}.page:last-child{page-break-after:auto}</style></head>"
                + "<body><div class=\"page\">张建国</div><div class=\"page\">2</div><script>document.body.innerHTML='x'</script></body></html>";
        String json = HttpApi.JSON.writeValueAsString(java.util.Map.of("bizType", "PATIENT_LABEL", "title", "标签/测试", "html", html));
        var r = send("POST", "/api/print", HIS, json);
        assertEquals(200, r.statusCode(), r.body());
        JsonNode d = body(r).path("data");
        assertEquals("HIS-PDF", d.path("printer").asText());
        assertEquals(2, d.path("pages").asInt(), "script must not run (it would collapse to 1 page)");
        Path pdf = Path.of(d.path("file").asText());
        assertTrue(pdf.startsWith(home.resolve("prints")));
        try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf.toFile())) {
            var box = doc.getPage(0).getMediaBox();
            assertEquals(50 / 25.4 * 72, box.getWidth(), 1.0);
            assertEquals(30 / 25.4 * 72, box.getHeight(), 1.0);
        }
        try (Stream<Path> s = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            assertTrue(s.noneMatch(p -> p.getFileName().toString().startsWith("his-print-")), "temp files cleaned");
        }
    }
}

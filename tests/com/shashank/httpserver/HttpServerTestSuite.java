package com.shashank.httpserver;

import com.shashank.httpserver.baselines.SingleThreadedHttpServer;
import com.shashank.httpserver.baselines.ThreadPerRequestHttpServer;
import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.server.HttpServerLifecycle;
import com.shashank.httpserver.server.ThreadPoolHttpServer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

/**
 * Pure-Java automated test suite verifying RFC-compliant HTTP/1.1 parsing, GET/POST handlers,
 * dynamic header routing, static file cache & security, keep-alive reuse, baseline modes, and
 * 250+ simultaneous connection burst resilience.
 */
public final class HttpServerTestSuite {

    private static int passed = 0;

    private HttpServerTestSuite() {}

    public static void main(String[] args) throws Exception {
        ServerConfig config = ServerConfig.builder()
                .host("127.0.0.1")
                .port(0)
                .corePoolSize(32)
                .maxPoolSize(128)
                .queueCapacity(2048)
                .acceptBacklog(1024)
                .maxBodyBytes(4096)
                .staticRoot(Path.of("public"))
                .cacheEnabled(true)
                .quiet(true)
                .build();

        try (ThreadPoolHttpServer server = new ThreadPoolHttpServer(config)) {
            server.startAsync();
            int port = server.localPort();
            String baseUrl = "http://127.0.0.1:" + port;
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();

            testStaticDeliveryAndCache(client, baseUrl);
            testConditionalAndGzip(client, baseUrl);
            testHeadAndOptions(client, baseUrl);
            testDynamicHeaderRouting(client, baseUrl);
            testPostAndSubmissions(client, baseUrl);
            testChunkedTransferEncoding("127.0.0.1", port);
            testSecurityAndRfcValidation("127.0.0.1", port);
            testPersistentKeepAliveReuse("127.0.0.1", port);
            testSimultaneousBurst260Connections("127.0.0.1", port, server);
        }

        testBaselineModes();
        System.out.println("\nALL TESTS PASSED (" + passed + " test groups verified).");
    }

    private static void testStaticDeliveryAndCache(HttpClient client, String baseUrl) throws Exception {
        HttpResponse<String> first = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/"))
                        .header("Accept", "text/html")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, first.statusCode(), "GET / HTML status");
        assertContains(first.headers().firstValue("Content-Type").orElse(""), "text/html", "HTML MIME");
        assertEquals("MISS", first.headers().firstValue("X-Cache").orElse(""), "First request cache MISS");
        assertContains(first.body(), "Custom Multithreaded HTTP Web Server", "index.html content");

        HttpResponse<String> second = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/"))
                        .header("Accept", "text/html")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, second.statusCode(), "Second GET / status");
        assertEquals("HIT", second.headers().firstValue("X-Cache").orElse(""), "Second request cache HIT");

        HttpResponse<String> css = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/styles.css")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, css.statusCode(), "GET /styles.css");
        assertContains(css.headers().firstValue("Content-Type").orElse(""), "text/css", "CSS MIME");

        HttpResponse<String> json = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/data/sample.json")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, json.statusCode(), "GET /data/sample.json");
        assertContains(json.headers().firstValue("Content-Type").orElse(""), "application/json", "JSON MIME");
        markPassed("testStaticDeliveryAndCache");
    }

    private static void testConditionalAndGzip(HttpClient client, String baseUrl) throws Exception {
        HttpResponse<byte[]> res = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/index.html"))
                        .header("Accept-Encoding", "gzip")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, res.statusCode(), "GET /index.html gzip status");
        assertEquals("gzip", res.headers().firstValue("Content-Encoding").orElse(""), "GZIP Content-Encoding");
        String eTag = res.headers().firstValue("ETag").orElse("");
        assertTrue(!eTag.isEmpty(), "ETag header present");

        String decompressed;
        try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(res.body()))) {
            decompressed = new String(gis.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertContains(decompressed, "Shashank Dimri", "Decompressed gzip HTML contains author");

        HttpResponse<String> notMod = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/index.html"))
                        .header("If-None-Match", eTag)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(304, notMod.statusCode(), "Conditional If-None-Match returns 304");
        assertTrue(notMod.body().isEmpty(), "304 response has empty body");
        markPassed("testConditionalAndGzip");
    }

    private static void testHeadAndOptions(HttpClient client, String baseUrl) throws Exception {
        RawHttpResult headRes = sendRaw(
                "127.0.0.1",
                URI.create(baseUrl).getPort(),
                "HEAD /index.html HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
        assertEquals(200, headRes.statusCode, "HEAD /index.html status");
        assertTrue(headRes.body.length == 0, "HEAD must not send body bytes");
        assertContains(headRes.headersRaw, "Content-Length:", "HEAD includes Content-Length");

        RawHttpResult optRes = sendRaw(
                "127.0.0.1",
                URI.create(baseUrl).getPort(),
                "OPTIONS /api/submissions HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
        assertEquals(204, optRes.statusCode, "OPTIONS /api/submissions status");
        assertContains(optRes.headersRaw, "POST", "OPTIONS Allow includes POST");
        markPassed("testHeadAndOptions");
    }

    private static void testDynamicHeaderRouting(HttpClient client, String baseUrl) throws Exception {
        HttpResponse<String> rootJson = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/"))
                        .header("Accept", "application/json")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, rootJson.statusCode(), "GET / Accept: application/json");
        assertEquals("root-json-negotiation",
                rootJson.headers().firstValue("X-Route-Rule").orElse(""),
                "Root JSON negotiation rule");
        assertContains(rootJson.body(), "\"service\":\"Custom Multithreaded HTTP Web Server\"", "Root JSON body");

        HttpResponse<String> v1 = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/info")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, v1.statusCode(), "GET /api/info v1");
        assertContains(v1.body(), "\"apiVersion\":\"v1\"", "v1 payload");

        HttpResponse<String> v2 = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/info"))
                        .header("X-API-Version", "2")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, v2.statusCode(), "GET /api/info v2");
        assertEquals("info-v2-header-routed",
                v2.headers().firstValue("X-Route-Rule").orElse(""),
                "v2 dynamic header route rule");
        assertContains(v2.body(), "\"apiVersion\":\"v2\"", "v2 payload");
        markPassed("testDynamicHeaderRouting");
    }

    private static void testPostAndSubmissions(HttpClient client, String baseUrl) throws Exception {
        HttpResponse<String> echo = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/echo?env=prod"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString("user=shashank&role=architect"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, echo.statusCode(), "POST /api/echo");
        assertContains(echo.body(), "\"env\":[\"prod\"]", "Query param decoded");
        assertContains(echo.body(), "\"user\":[\"shashank\"]", "Form param decoded");

        HttpResponse<String> strictRejected = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/submissions"))
                        .header("X-Route-Profile", "strict")
                        .header("Content-Type", "text/plain")
                        .POST(HttpRequest.BodyPublishers.ofString("hello"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(415, strictRejected.statusCode(), "Strict header route rejects non-JSON");

        HttpResponse<String> strictAccepted = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/submissions"))
                        .header("X-Route-Profile", "strict")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"metric\":\"throughput\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(201, strictAccepted.statusCode(), "Strict header route creates resource");
        String location = strictAccepted.headers().firstValue("Location").orElse("");
        assertTrue(location.startsWith("/api/items/"), "Location header returned");

        HttpResponse<String> itemHtml = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + location))
                        .header("Accept", "text/html")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, itemHtml.statusCode(), "GET item HTML negotiated");
        assertContains(itemHtml.body(), "<h1>Submission #", "HTML body for item");
        markPassed("testPostAndSubmissions");
    }

    private static void testChunkedTransferEncoding(String host, int port) throws Exception {
        String raw = "POST /api/echo HTTP/1.1\r\n"
                + "Host: localhost\r\n"
                + "Transfer-Encoding: chunked\r\n"
                + "Connection: close\r\n\r\n"
                + "5\r\nhello\r\n"
                + "6\r\n world\r\n"
                + "0\r\n\r\n";
        RawHttpResult res = sendRaw(host, port, raw);
        assertEquals(200, res.statusCode, "Chunked POST status");
        assertContains(new String(res.body, StandardCharsets.UTF_8), "\"body\":\"hello world\"", "Chunked body assembled");
        markPassed("testChunkedTransferEncoding");
    }

    private static void testSecurityAndRfcValidation(String host, int port) throws Exception {
        assertEquals(403,
                sendRaw(host, port, "GET /../../etc/passwd HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n").statusCode,
                "Path traversal blocked");
        assertEquals(403,
                sendRaw(host, port, "GET /%2e%2e/src/Main.java HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n").statusCode,
                "Encoded path traversal blocked");
        assertEquals(400,
                sendRaw(host, port, "GET /api/health HTTP/1.1\r\nConnection: close\r\n\r\n").statusCode,
                "HTTP/1.1 missing Host rejected");
        assertEquals(200,
                sendRaw(host, port, "GET /api/health HTTP/1.0\r\n\r\n").statusCode,
                "HTTP/1.0 without Host allowed");
        assertEquals(405,
                sendRaw(host, port, "DELETE /api/health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n").statusCode,
                "Unsupported method returns 405");
        assertEquals(505,
                sendRaw(host, port, "GET / HTTP/2.0\r\nHost: localhost\r\nConnection: close\r\n\r\n").statusCode,
                "Unsupported HTTP version returns 505");
        assertEquals(400,
                sendRaw(host, port, "GET /%ZZ HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n").statusCode,
                "Invalid percent escape returns 400");
        assertEquals(400,
                sendRaw(host, port, "POST /api/echo HTTP/1.1\r\nHost: localhost\r\nContent-Length: 5\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n0\r\n\r\n").statusCode,
                "Smuggling Content-Length + Transfer-Encoding rejected");
        assertEquals(413,
                sendRaw(host, port, "POST /api/echo HTTP/1.1\r\nHost: localhost\r\nContent-Length: 999999\r\nConnection: close\r\n\r\n").statusCode,
                "Oversized payload rejected with 413");
        markPassed("testSecurityAndRfcValidation");
    }

    private static void testPersistentKeepAliveReuse(String host, int port) throws Exception {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 3000);
            socket.setSoTimeout(3000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            for (int i = 0; i < 3; i++) {
                String connHeader = (i == 2) ? "close" : "keep-alive";
                String req = "GET /api/health HTTP/1.1\r\nHost: localhost\r\nConnection: " + connHeader + "\r\n\r\n";
                out.write(req.getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                RawHttpResult res = readSingleResponse(in, true);
                assertEquals(200, res.statusCode, "Keep-alive request #" + (i + 1));
            }
        }
        markPassed("testPersistentKeepAliveReuse");
    }

    private static void testSimultaneousBurst260Connections(
            String host, int port, ThreadPoolHttpServer server) throws Exception {
        int concurrentClients = 260;
        CountDownLatch ready = new CountDownLatch(concurrentClients);
        CountDownLatch fire = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(concurrentClients);
        List<Future<?>> futures = new ArrayList<>(concurrentClients);

        for (int i = 0; i < concurrentClients; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                fire.await();
                RawHttpResult res = sendRaw(
                        host,
                        port,
                        "GET /api/benchmark/work HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
                if (res.statusCode == 200) {
                    successCount.incrementAndGet();
                }
                return null;
            }));
        }

        assertTrue(ready.await(10, TimeUnit.SECONDS), "All 260 client threads ready");
        fire.countDown();
        for (Future<?> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertEquals(concurrentClients, successCount.get(), "All 260 simultaneous requests succeeded");
        assertEquals(0L, server.metrics().rejectedConnections(), "0 rejected connections");
        markPassed("testSimultaneousBurst260Connections");
    }

    private static void testBaselineModes() throws Exception {
        for (ServerConfig.ServerMode mode : List.of(
                ServerConfig.ServerMode.SINGLE_THREADED,
                ServerConfig.ServerMode.MULTI_THREADED)) {
            ServerConfig cfg = ServerConfig.builder()
                    .host("127.0.0.1")
                    .port(0)
                    .mode(mode)
                    .staticRoot(Path.of("public"))
                    .quiet(true)
                    .build();
            try (HttpServerLifecycle server = Main.createServer(cfg)) {
                server.startAsync();
                RawHttpResult res = sendRaw(
                        "127.0.0.1",
                        server.localPort(),
                        "GET /api/health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
                assertEquals(200, res.statusCode, mode.flag() + " /api/health status");
            }
        }
        markPassed("testBaselineModes");
    }

    private static RawHttpResult sendRaw(String host, int port, String rawRequest) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout(5000);
            OutputStream out = socket.getOutputStream();
            out.write(rawRequest.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            boolean expectBody = !rawRequest.startsWith("HEAD ");
            return readSingleResponse(socket.getInputStream(), expectBody);
        }
    }

    private static RawHttpResult readSingleResponse(InputStream in, boolean expectBody) throws IOException {
        ByteArrayOutputStream headerBuf = new ByteArrayOutputStream();
        int prev1 = 0, prev2 = 0, prev3 = 0;
        while (true) {
            int b = in.read();
            if (b < 0) {
                throw new IOException("Unexpected EOF before end of HTTP headers");
            }
            headerBuf.write(b);
            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') {
                break;
            }
            prev3 = prev2;
            prev2 = prev1;
            prev1 = b;
        }
        String headersRaw = headerBuf.toString(StandardCharsets.ISO_8859_1);
        String[] lines = headersRaw.split("\r\n");
        int statusCode = Integer.parseInt(lines[0].split(" ")[1]);
        int contentLength = 0;
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                contentLength = Integer.parseInt(lines[i].substring(15).trim());
            }
        }
        boolean hasBody = expectBody && statusCode != 204 && statusCode != 304;
        int readLen = hasBody ? contentLength : 0;
        byte[] body = new byte[readLen];
        int offset = 0;
        while (offset < readLen) {
            int read = in.read(body, offset, readLen - offset);
            if (read < 0) {
                throw new IOException("Truncated response body");
            }
            offset += read;
        }
        return new RawHttpResult(statusCode, headersRaw, body);
    }

    private static void markPassed(String name) {
        passed++;
        System.out.println("[PASS] " + name);
    }

    private static void assertEquals(int expected, int actual, String label) {
        if (expected != actual) {
            throw new AssertionError(label + " — expected " + expected + " but got " + actual);
        }
    }

    private static void assertEquals(long expected, long actual, String label) {
        if (expected != actual) {
            throw new AssertionError(label + " — expected " + expected + " but got " + actual);
        }
    }

    private static void assertEquals(String expected, String actual, String label) {
        if (!expected.equals(actual)) {
            throw new AssertionError(label + " — expected '" + expected + "' but got '" + actual + "'");
        }
    }

    private static void assertContains(String haystack, String needle, String label) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError(label + " — expected to contain '" + needle + "' in '" + haystack + "'");
        }
    }

    private static void assertTrue(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError("Assertion failed: " + label);
        }
    }

    private record RawHttpResult(int statusCode, String headersRaw, byte[] body) {}
}

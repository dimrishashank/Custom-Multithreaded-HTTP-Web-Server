package com.shashank.httpserver;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.server.HttpServerLifecycle;
import com.shashank.httpserver.server.ThreadPoolHttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Pure-Java HTTP/1.1 concurrent load generator and latency benchmark comparing:
 * <ol>
 *   <li>260+ simultaneous client socket bursts (verifying 0% socket drops)</li>
 *   <li>10,500+ mixed HTTP GET/POST &amp; dynamic header requests across 300 concurrent clients</li>
 *   <li>Uncached disk I/O vs. In-memory cached static file delivery</li>
 *   <li>Single-Threaded vs. Thread-Per-Request vs. Bounded ThreadPool concurrency modes</li>
 * </ol>
 */
public final class LoadBenchmark {

    private LoadBenchmark() {}

    public static void main(String[] args) throws Exception {
        System.out.println("=== Custom Multithreaded HTTP Web Server — Benchmark Suite ===");

        runSimultaneousSocketBurst(300);
        runSustainedThroughput10k(300, 35);
        runStaticCacheComparison(64, 60);
        runConcurrencyModeComparison(64, 24);
    }

    private static void runSimultaneousSocketBurst(int concurrentClients) throws Exception {
        ServerConfig cfg = baseConfig(ServerConfig.ServerMode.THREAD_POOL, true);
        try (ThreadPoolHttpServer server = new ThreadPoolHttpServer(cfg)) {
            server.startAsync();
            int port = server.localPort();

            // Warm up JIT & cache
            sendWarmup(port);

            CountDownLatch ready = new CountDownLatch(concurrentClients);
            CountDownLatch go = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(concurrentClients);
            AtomicInteger ok = new AtomicInteger();
            AtomicInteger drops = new AtomicInteger();
            long[] latenciesNanos = new long[concurrentClients];

            ExecutorService clients = Executors.newFixedThreadPool(concurrentClients);
            for (int i = 0; i < concurrentClients; i++) {
                final int idx = i;
                clients.submit(() -> {
                    try {
                        ready.countDown();
                        go.await();
                        long t0 = System.nanoTime();
                        int status = singleRawRequest(
                                "127.0.0.1",
                                port,
                                "GET /index.html HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
                        latenciesNanos[idx] = System.nanoTime() - t0;
                        if (status == 200) {
                            ok.incrementAndGet();
                        } else {
                            drops.incrementAndGet();
                        }
                    } catch (Exception ex) {
                        drops.incrementAndGet();
                    } finally {
                        done.countDown();
                    }
                });
            }

            ready.await(15, TimeUnit.SECONDS);
            long wallStart = System.nanoTime();
            go.countDown();
            done.await(30, TimeUnit.SECONDS);
            long wallNanos = System.nanoTime() - wallStart;
            clients.shutdownNow();

            printSummary(
                    "1) Simultaneous Connection Burst (" + concurrentClients + " concurrent sockets)",
                    concurrentClients,
                    ok.get(),
                    drops.get(),
                    wallNanos,
                    latenciesNanos,
                    server.metrics().rejectedConnections());
        }
    }

    private static void runSustainedThroughput10k(int concurrentWorkers, int requestsPerWorker)
            throws Exception {
        int totalRequests = concurrentWorkers * requestsPerWorker;
        ServerConfig cfg = baseConfig(ServerConfig.ServerMode.THREAD_POOL, true);
        try (ThreadPoolHttpServer server = new ThreadPoolHttpServer(cfg)) {
            server.startAsync();
            int port = server.localPort();
            sendWarmup(port);

            BenchmarkResult result = executeKeepAliveWorkload(
                    "127.0.0.1", port, concurrentWorkers, requestsPerWorker, true);
            printSummary(
                    "2) Sustained Mixed GET/POST Throughput (" + totalRequests + " requests, c="
                            + concurrentWorkers + ")",
                    totalRequests,
                    result.ok,
                    result.failed,
                    result.wallNanos,
                    result.latenciesNanos,
                    server.metrics().rejectedConnections());
        }
    }

    private static void runStaticCacheComparison(int concurrentWorkers, int requestsPerWorker)
            throws Exception {
        int total = concurrentWorkers * requestsPerWorker;
        BenchmarkResult uncached;
        try (HttpServerLifecycle srv = Main.createServer(baseConfig(ServerConfig.ServerMode.THREAD_POOL, false))) {
            srv.startAsync();
            sendWarmup(srv.localPort());
            uncached = executeStaticGetWorkload("127.0.0.1", srv.localPort(), concurrentWorkers, requestsPerWorker);
        }

        BenchmarkResult cached;
        try (HttpServerLifecycle srv = Main.createServer(baseConfig(ServerConfig.ServerMode.THREAD_POOL, true))) {
            srv.startAsync();
            sendWarmup(srv.localPort());
            cached = executeStaticGetWorkload("127.0.0.1", srv.localPort(), concurrentWorkers, requestsPerWorker);
        }

        double uncachedAvgMs = meanMs(uncached.latenciesNanos);
        double cachedAvgMs = meanMs(cached.latenciesNanos);
        double latencyReductionPct = uncachedAvgMs > 0
                ? ((uncachedAvgMs - cachedAvgMs) / uncachedAvgMs) * 100.0
                : 0.0;

        System.out.println("\n--- 3) Static File Delivery Optimization (" + total + " GET /index.html, c="
                + concurrentWorkers + ") ---");
        System.out.printf("Uncached Disk I/O : avg=%.3f ms, p95=%.3f ms, throughput=%.1f req/s%n",
                uncachedAvgMs, percentileMs(uncached.latenciesNanos, 95),
                throughput(uncached.ok, uncached.wallNanos));
        System.out.printf("In-Memory Cache   : avg=%.3f ms, p95=%.3f ms, throughput=%.1f req/s%n",
                cachedAvgMs, percentileMs(cached.latenciesNanos, 95),
                throughput(cached.ok, cached.wallNanos));
        System.out.printf("Measured Avg Latency Reduction: %.2f%%%n", latencyReductionPct);
    }

    private static void runConcurrencyModeComparison(int concurrentWorkers, int requestsPerWorker)
            throws Exception {
        int total = concurrentWorkers * requestsPerWorker;
        System.out.println("\n--- 4) Architecture Comparison (" + total + " HTTP requests, c="
                + concurrentWorkers + ") ---");
        for (ServerConfig.ServerMode mode : new ServerConfig.ServerMode[] {
                ServerConfig.ServerMode.SINGLE_THREADED,
                ServerConfig.ServerMode.MULTI_THREADED,
                ServerConfig.ServerMode.THREAD_POOL}) {
            ServerConfig cfg = baseConfig(mode, true);
            try (HttpServerLifecycle srv = Main.createServer(cfg)) {
                srv.startAsync();
                sendWarmup(srv.localPort());
                boolean useKeepAlive = mode != ServerConfig.ServerMode.SINGLE_THREADED;
                BenchmarkResult res = executeKeepAliveWorkload(
                        "127.0.0.1", srv.localPort(), concurrentWorkers, requestsPerWorker, useKeepAlive);
                System.out.printf("%-15s | ok=%d/%d | avg=%.3f ms | p95=%.3f ms | throughput=%.1f req/s%n",
                        mode.flag(),
                        res.ok,
                        total,
                        meanMs(res.latenciesNanos),
                        percentileMs(res.latenciesNanos, 95),
                        throughput(res.ok, res.wallNanos));
            }
        }
    }

    private static BenchmarkResult executeKeepAliveWorkload(
            String host, int port, int workers, int reqsPerWorker, boolean keepAlive)
            throws Exception {
        int total = workers * reqsPerWorker;
        long[] latencies = new long[total];
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(workers);
        ExecutorService exec = Executors.newFixedThreadPool(workers);

        byte[] getStatic = "GET /index.html HTTP/1.1\r\nHost: localhost\r\nConnection: keep-alive\r\n\r\n"
                .getBytes(StandardCharsets.ISO_8859_1);
        byte[] getHeaderV2 = "GET /api/info HTTP/1.1\r\nHost: localhost\r\nX-API-Version: 2\r\nConnection: keep-alive\r\n\r\n"
                .getBytes(StandardCharsets.ISO_8859_1);
        byte[] postPayload = ("POST /api/echo HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                + "Content-Length: 23\r\nConnection: keep-alive\r\n\r\n{\"bench\":\"concurrency\"}")
                .getBytes(StandardCharsets.ISO_8859_1);

        for (int w = 0; w < workers; w++) {
            final int workerIdx = w;
            exec.submit(() -> {
                try {
                    ready.countDown();
                    go.await();
                    if (keepAlive) {
                        try (Socket socket = new Socket()) {
                            socket.setTcpNoDelay(true);
                            socket.connect(new InetSocketAddress(host, port), 10_000);
                            socket.setSoTimeout(10_000);
                            OutputStream out = socket.getOutputStream();
                            InputStream in = socket.getInputStream();
                            for (int r = 0; r < reqsPerWorker; r++) {
                                byte[] req = switch (r % 3) {
                                    case 0 -> getStatic;
                                    case 1 -> getHeaderV2;
                                    default -> postPayload;
                                };
                                long t0 = System.nanoTime();
                                out.write(req);
                                out.flush();
                                int status = readHttpStatusAndDrain(in);
                                latencies[workerIdx * reqsPerWorker + r] = System.nanoTime() - t0;
                                if (status == 200) {
                                    ok.incrementAndGet();
                                } else {
                                    failed.incrementAndGet();
                                }
                            }
                        }
                    } else {
                        for (int r = 0; r < reqsPerWorker; r++) {
                            long t0 = System.nanoTime();
                            int status = singleRawRequest(
                                    host,
                                    port,
                                    "GET /index.html HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
                            latencies[workerIdx * reqsPerWorker + r] = System.nanoTime() - t0;
                            if (status == 200) {
                                ok.incrementAndGet();
                            } else {
                                failed.incrementAndGet();
                            }
                        }
                    }
                } catch (Exception ex) {
                    failed.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        ready.await(15, TimeUnit.SECONDS);
        long tStart = System.nanoTime();
        go.countDown();
        done.await(60, TimeUnit.SECONDS);
        long wallNanos = System.nanoTime() - tStart;
        exec.shutdownNow();
        return new BenchmarkResult(ok.get(), failed.get(), wallNanos, latencies);
    }

    private static BenchmarkResult executeStaticGetWorkload(
            String host, int port, int workers, int reqsPerWorker) throws Exception {
        int total = workers * reqsPerWorker;
        long[] latencies = new long[total];
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(workers);
        ExecutorService exec = Executors.newFixedThreadPool(workers);
        byte[] getStatic = "GET /index.html HTTP/1.1\r\nHost: localhost\r\nConnection: keep-alive\r\n\r\n"
                .getBytes(StandardCharsets.ISO_8859_1);

        for (int w = 0; w < workers; w++) {
            final int workerIdx = w;
            exec.submit(() -> {
                try {
                    ready.countDown();
                    go.await();
                    try (Socket socket = new Socket()) {
                        socket.setTcpNoDelay(true);
                        socket.connect(new InetSocketAddress(host, port), 10_000);
                        socket.setSoTimeout(10_000);
                        OutputStream out = socket.getOutputStream();
                        InputStream in = socket.getInputStream();
                        for (int r = 0; r < reqsPerWorker; r++) {
                            long t0 = System.nanoTime();
                            out.write(getStatic);
                            out.flush();
                            int status = readHttpStatusAndDrain(in);
                            latencies[workerIdx * reqsPerWorker + r] = System.nanoTime() - t0;
                            if (status == 200) {
                                ok.incrementAndGet();
                            } else {
                                failed.incrementAndGet();
                            }
                        }
                    }
                } catch (Exception ex) {
                    failed.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        ready.await(15, TimeUnit.SECONDS);
        long tStart = System.nanoTime();
        go.countDown();
        done.await(60, TimeUnit.SECONDS);
        long wallNanos = System.nanoTime() - tStart;
        exec.shutdownNow();
        return new BenchmarkResult(ok.get(), failed.get(), wallNanos, latencies);
    }

    private static void sendWarmup(int port) throws IOException {
        for (int i = 0; i < 150; i++) {
            singleRawRequest(
                    "127.0.0.1",
                    port,
                    "GET /index.html HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
            singleRawRequest(
                    "127.0.0.1",
                    port,
                    "GET /api/info HTTP/1.1\r\nHost: localhost\r\nX-API-Version: 2\r\nConnection: close\r\n\r\n");
        }
    }

    private static int singleRawRequest(String host, int port, String req) throws IOException {
        try (Socket socket = new Socket()) {
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(host, port), 10_000);
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            out.write(req.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            return readHttpStatusAndDrain(socket.getInputStream());
        }
    }

    private static int readHttpStatusAndDrain(InputStream in) throws IOException {
        StringBuilder headers = new StringBuilder(256);
        int p3 = 0, p2 = 0, p1 = 0;
        while (true) {
            int b = in.read();
            if (b < 0) {
                throw new IOException("EOF while reading response headers");
            }
            headers.append((char) b);
            if (p3 == '\r' && p2 == '\n' && p1 == '\r' && b == '\n') {
                break;
            }
            p3 = p2;
            p2 = p1;
            p1 = b;
        }
        String headerText = headers.toString();
        int firstCrlf = headerText.indexOf("\r\n");
        String statusLine = firstCrlf > 0 ? headerText.substring(0, firstCrlf) : headerText;
        int statusCode = Integer.parseInt(statusLine.split(" ")[1]);

        int contentLength = 0;
        for (String line : headerText.split("\r\n")) {
            if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                contentLength = Integer.parseInt(line.substring(15).trim());
                break;
            }
        }
        int remaining = contentLength;
        byte[] discard = new byte[4096];
        while (remaining > 0) {
            int read = in.read(discard, 0, Math.min(discard.length, remaining));
            if (read < 0) {
                throw new IOException("Truncated response body");
            }
            remaining -= read;
        }
        return statusCode;
    }

    private static ServerConfig baseConfig(ServerConfig.ServerMode mode, boolean cache) {
        return ServerConfig.builder()
                .host("127.0.0.1")
                .port(0)
                .mode(mode)
                .corePoolSize(32)
                .maxPoolSize(128)
                .queueCapacity(4096)
                .acceptBacklog(1024)
                .staticRoot(Path.of("public"))
                .cacheEnabled(cache)
                .keepAliveMaxRequests(200)
                .quiet(true)
                .build();
    }

    private static void printSummary(
            String title,
            int total,
            int ok,
            int failed,
            long wallNanos,
            long[] latenciesNanos,
            long rejectedConnections) {
        double successRate = total > 0 ? (ok * 100.0) / total : 0.0;
        System.out.println("\n--- " + title + " ---");
        System.out.printf("Completed: %d/%d (%.2f%% success, %d failed/dropped, %d server-rejected)%n",
                ok, total, successRate, failed, rejectedConnections);
        System.out.printf("Wall time: %.2f ms | Throughput: %.1f req/s%n",
                wallNanos / 1_000_000.0, throughput(ok, wallNanos));
        System.out.printf("Latency  : avg=%.3f ms | p50=%.3f ms | p95=%.3f ms | p99=%.3f ms%n",
                meanMs(latenciesNanos),
                percentileMs(latenciesNanos, 50),
                percentileMs(latenciesNanos, 95),
                percentileMs(latenciesNanos, 99));
    }

    private static double throughput(int ok, long wallNanos) {
        return wallNanos > 0 ? ok / (wallNanos / 1_000_000_000.0) : 0.0;
    }

    private static double meanMs(long[] nanos) {
        long sum = 0;
        int count = 0;
        for (long v : nanos) {
            if (v > 0) {
                sum += v;
                count++;
            }
        }
        return count == 0 ? 0.0 : (sum / (double) count) / 1_000_000.0;
    }

    private static double percentileMs(long[] nanos, int p) {
        long[] copy = Arrays.stream(nanos).filter(v -> v > 0).sorted().toArray();
        if (copy.length == 0) {
            return 0.0;
        }
        int idx = Math.min(copy.length - 1, (int) Math.ceil((p / 100.0) * copy.length) - 1);
        return copy[Math.max(0, idx)] / 1_000_000.0;
    }

    private record BenchmarkResult(int ok, int failed, long wallNanos, long[] latenciesNanos) {}
}

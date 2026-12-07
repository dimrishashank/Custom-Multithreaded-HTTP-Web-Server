package com.shashank.httpserver.routing;

import com.shashank.httpserver.http.HttpMethod;
import com.shashank.httpserver.http.HttpRequest;
import com.shashank.httpserver.http.HttpResponse;
import com.shashank.httpserver.http.HttpStatus;
import com.shashank.httpserver.metrics.ServerMetrics;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Registers the default REST API, content-negotiated, version-header-routed, and static fallback
 * endpoints on a {@link DynamicHeaderRouter}.
 */
public final class DefaultRoutes {

    private static final int MAX_STORED_SUBMISSIONS = 200;

    private DefaultRoutes() {}

    public static void register(DynamicHeaderRouter router) {
        AtomicLong submissionSeq = new AtomicLong(1);
        ConcurrentHashMap<String, Map<String, Object>> submissionStore = new ConcurrentHashMap<>();
        ConcurrentLinkedDeque<String> submissionOrder = new ConcurrentLinkedDeque<>();

        // Dynamic header route on root path: JSON for API clients, static HTML for browsers
        router.register(
                HttpMethod.GET,
                "/",
                List.of(HeaderRule.prefersJson()),
                "root-json-negotiation",
                ctx -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("service", "Custom Multithreaded HTTP Web Server");
                    payload.put("author", "Shashank Dimri");
                    payload.put("mode", ctx.config().mode().flag());
                    payload.put("cacheEnabled", ctx.config().cacheEnabled());
                    payload.put("endpoints", List.of(
                            "/api/health",
                            "/api/metrics",
                            "/api/routes",
                            "/api/info",
                            "/api/items/{id}",
                            "/api/echo",
                            "/api/submissions"));
                    return HttpResponse.json(HttpStatus.OK, JsonUtil.toJson(payload))
                            .header("Vary", "Accept, X-Response-Format");
                });

        router.register(
                HttpMethod.GET,
                "/api/health",
                "health-check",
                ctx -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("status", "UP");
                    payload.put("mode", ctx.config().mode().flag());
                    payload.put("uptimeMs", ctx.metrics().uptimeMillis());
                    payload.put("activeConnections", ctx.metrics().activeConnections());
                    return HttpResponse.json(HttpStatus.OK, JsonUtil.toJson(payload))
                            .header("Cache-Control", "no-store");
                });

        router.register(
                HttpMethod.GET,
                "/api/metrics",
                "server-metrics",
                ctx -> {
                    ServerMetrics m = ctx.metrics();
                    ServerMetrics.PoolSnapshot pool = m.threadPoolSnapshot();
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("mode", ctx.config().mode().flag());
                    payload.put("uptimeMs", m.uptimeMillis());
                    payload.put("acceptedConnections", m.acceptedConnections());
                    payload.put("rejectedConnections", m.rejectedConnections());
                    payload.put("activeConnections", m.activeConnections());
                    payload.put("peakActiveConnections", m.peakActiveConnections());
                    payload.put("totalRequests", m.totalRequests());
                    payload.put("methods", Map.of(
                            "GET", m.getRequests(),
                            "POST", m.postRequests(),
                            "HEAD", m.headRequests(),
                            "OTHER", m.otherRequests()));
                    payload.put("statuses", Map.of(
                            "2xx", m.status2xx(),
                            "3xx", m.status3xx(),
                            "4xx", m.status4xx(),
                            "5xx", m.status5xx()));
                    payload.put("cache", Map.of(
                            "enabled", ctx.config().cacheEnabled(),
                            "entries", ctx.staticFileHandler().cacheEntryCount(),
                            "hits", m.cacheHits(),
                            "misses", m.cacheMisses(),
                            "bypasses", m.cacheBypasses()));
                    payload.put("latencyMs", Map.of(
                            "avg", Math.round(m.averageLatencyMs() * 1000.0) / 1000.0,
                            "max", Math.round(m.maxLatencyMs() * 1000.0) / 1000.0));
                    payload.put("threadPool", Map.of(
                            "activeThreads", pool.activeThreads(),
                            "currentPoolSize", pool.currentPoolSize(),
                            "largestPoolSize", pool.largestPoolSize(),
                            "queuedTasks", pool.queuedTasks(),
                            "completedTasks", pool.completedTasks()));
                    return HttpResponse.json(HttpStatus.OK, JsonUtil.toJson(payload))
                            .header("Cache-Control", "no-store");
                });

        router.register(
                HttpMethod.GET,
                "/api/routes",
                "route-table-inspection",
                ctx -> {
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (RouteDefinition def : router.routes()) {
                        List<String> rules = new ArrayList<>();
                        for (HeaderRule r : def.headerRules()) {
                            rules.add(r.description());
                        }
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("method", def.method().name());
                        item.put("pattern", def.pattern());
                        item.put("headerRules", rules);
                        item.put("description", def.description());
                        list.add(item);
                    }
                    return HttpResponse.json(HttpStatus.OK, JsonUtil.toJson(Map.of("routes", list)));
                });

        // Header-versioned route v1 (default) vs v2 (X-API-Version: 2)
        router.register(
                HttpMethod.GET,
                "/api/info",
                "info-v1-default",
                ctx -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("apiVersion", "v1");
                    payload.put("server", "Shashank-HTTP-Core/1.0");
                    payload.put("author", "Shashank Dimri");
                    payload.put("protocol", ctx.request().httpVersion());
                    return HttpResponse.json(HttpStatus.OK, JsonUtil.toJson(payload))
                            .header("Vary", "X-API-Version");
                });

        router.register(
                HttpMethod.GET,
                "/api/info",
                List.of(HeaderRule.exact("X-API-Version", "2")),
                "info-v2-header-routed",
                ctx -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("apiVersion", "v2");
                    payload.put("server", "Shashank-HTTP-Core/1.0");
                    payload.put("author", "Shashank Dimri");
                    payload.put("github", "https://github.com/dimrishashank");
                    payload.put("architecture", Map.of(
                            "transport", "Raw TCP/IP ServerSocket",
                            "concurrencyMode", ctx.config().mode().flag(),
                            "corePoolSize", ctx.config().corePoolSize(),
                            "maxPoolSize", ctx.config().maxPoolSize(),
                            "queueCapacity", ctx.config().queueCapacity(),
                            "acceptBacklog", ctx.config().acceptBacklog(),
                            "staticCacheEnabled", ctx.config().cacheEnabled()));
                    return HttpResponse.json(HttpStatus.OK, JsonUtil.toJson(payload))
                            .header("Vary", "X-API-Version");
                });

        router.register(
                HttpMethod.GET,
                "/api/benchmark/work",
                "benchmark-fast-endpoint",
                ctx -> HttpResponse.json(HttpStatus.OK, "{\"ok\":true,\"engine\":\"core-java\"}"));

        router.register(
                HttpMethod.POST,
                "/api/echo",
                "post-echo",
                ctx -> {
                    HttpRequest req = ctx.request();
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("method", req.method().name());
                    payload.put("path", req.path());
                    payload.put("queryParams", req.queryParams());
                    payload.put("formParams", req.formParams());
                    payload.put("contentType", req.header("content-type"));
                    payload.put("contentLength", req.body().length);
                    payload.put("body", req.bodyAsUtf8());
                    return HttpResponse.json(HttpStatus.OK, JsonUtil.toJson(payload));
                });

        router.register(
                HttpMethod.POST,
                "/api/submissions",
                "post-submission-standard",
                ctx -> storeSubmission(ctx.request(), submissionSeq, submissionStore, submissionOrder, false));

        router.register(
                HttpMethod.POST,
                "/api/submissions",
                List.of(HeaderRule.exact("X-Route-Profile", "strict")),
                "post-submission-strict-header",
                ctx -> storeSubmission(ctx.request(), submissionSeq, submissionStore, submissionOrder, true));

        router.register(
                HttpMethod.GET,
                "/api/items/{id}",
                "get-item-json",
                ctx -> {
                    String id = ctx.pathParam("id");
                    Map<String, Object> item = submissionStore.get(id);
                    if (item == null) {
                        return HttpResponse.errorJson(HttpStatus.NOT_FOUND, "Item not found: " + id);
                    }
                    return HttpResponse.json(HttpStatus.OK, JsonUtil.toJson(item));
                });

        router.register(
                HttpMethod.GET,
                "/api/items/{id}",
                List.of(HeaderRule.containsIgnoreCase("Accept", "text/html")),
                "get-item-html-negotiated",
                ctx -> {
                    String id = ctx.pathParam("id");
                    Map<String, Object> item = submissionStore.get(id);
                    if (item == null) {
                        return HttpResponse.html(
                                HttpStatus.NOT_FOUND,
                                "<html><body><h1>404 - Item Not Found</h1><p>ID: "
                                        + escapeHtml(id)
                                        + "</p></body></html>");
                    }
                    String html = "<html><body><h1>Submission #"
                            + escapeHtml(id)
                            + "</h1><pre>"
                            + escapeHtml(JsonUtil.toJson(item))
                            + "</pre></body></html>";
                    return HttpResponse.html(HttpStatus.OK, html).header("Vary", "Accept");
                });
    }

    private static HttpResponse storeSubmission(
            HttpRequest req,
            AtomicLong submissionSeq,
            ConcurrentHashMap<String, Map<String, Object>> store,
            ConcurrentLinkedDeque<String> order,
            boolean strictMode) {
        if (strictMode) {
            String ct = req.header("content-type");
            if (ct == null || !ct.toLowerCase(java.util.Locale.ROOT).contains("application/json")) {
                return HttpResponse.errorJson(
                        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                        "Strict profile requires Content-Type: application/json");
            }
            if (req.body().length == 0) {
                return HttpResponse.errorJson(
                        HttpStatus.BAD_REQUEST, "Strict profile requires non-empty JSON body");
            }
        }
        String id = String.valueOf(submissionSeq.getAndIncrement());
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("id", id);
        record.put("profile", strictMode ? "strict" : "standard");
        record.put("receivedBytes", req.body().length);
        record.put("body", req.bodyAsUtf8());
        record.put("formParams", req.formParams());
        record.put("createdAtMillis", System.currentTimeMillis());

        store.put(id, record);
        order.offer(id);
        while (store.size() > MAX_STORED_SUBMISSIONS) {
            String oldest = order.poll();
            if (oldest == null) {
                break;
            }
            store.remove(oldest);
        }

        return HttpResponse.json(HttpStatus.CREATED, JsonUtil.toJson(record))
                .header("Location", "/api/items/" + id);
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}

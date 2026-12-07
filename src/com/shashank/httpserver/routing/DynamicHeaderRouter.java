package com.shashank.httpserver.routing;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.http.HttpMethod;
import com.shashank.httpserver.http.HttpRequest;
import com.shashank.httpserver.http.HttpResponse;
import com.shashank.httpserver.http.HttpStatus;
import com.shashank.httpserver.metrics.ServerMetrics;
import com.shashank.httpserver.staticfiles.StaticFileHandler;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dynamic header-aware HTTP router supporting exact/parameterized path matching, header predicate
 * specificity ranking, automatic OPTIONS/405 method negotiation, and static file fallback.
 */
public final class DynamicHeaderRouter {

    private final List<RouteDefinition> routes = new ArrayList<>();
    private final ServerConfig config;
    private final ServerMetrics metrics;
    private final StaticFileHandler staticFileHandler;

    public DynamicHeaderRouter(
            ServerConfig config, ServerMetrics metrics, StaticFileHandler staticFileHandler) {
        this.config = config;
        this.metrics = metrics;
        this.staticFileHandler = staticFileHandler;
    }

    public DynamicHeaderRouter register(
            HttpMethod method, String pattern, String description, RouteHandler handler) {
        routes.add(new RouteDefinition(method, pattern, List.of(), description, handler));
        return this;
    }

    public DynamicHeaderRouter register(
            HttpMethod method,
            String pattern,
            List<HeaderRule> headerRules,
            String description,
            RouteHandler handler) {
        routes.add(new RouteDefinition(method, pattern, headerRules, description, handler));
        return this;
    }

    public List<RouteDefinition> routes() {
        return Collections.unmodifiableList(routes);
    }

    public HttpResponse route(HttpRequest request) {
        HttpMethod method = request.method();
        String path = request.path();

        if (method == HttpMethod.OPTIONS && "*".equals(path)) {
            return HttpResponse.empty(HttpStatus.NO_CONTENT).header("Allow", HttpMethod.ALLOW_ALL);
        }

        RouteDefinition bestRoute = null;
        Map<String, String> bestParams = null;
        Set<String> allowedMethodsForPath = new LinkedHashSet<>();

        for (RouteDefinition candidate : routes) {
            Map<String, String> params = candidate.matchPath(path);
            if (params == null) {
                continue;
            }
            allowedMethodsForPath.add(candidate.method().name());
            if (candidate.method() == HttpMethod.GET) {
                allowedMethodsForPath.add(HttpMethod.HEAD.name());
            }

            boolean methodMatches = candidate.method() == method
                    || (method == HttpMethod.HEAD && candidate.method() == HttpMethod.GET);
            if (!methodMatches) {
                continue;
            }

            if (candidate.matchesHeaders(request)) {
                if (bestRoute == null || candidate.specificityScore() > bestRoute.specificityScore()) {
                    bestRoute = candidate;
                    bestParams = params;
                }
            }
        }

        if (bestRoute != null) {
            RouteContext ctx = new RouteContext(request, bestParams, config, metrics, staticFileHandler);
            HttpResponse response = bestRoute.handler().handle(ctx);
            if (!response.headers().containsKey("X-Route-Rule")) {
                response.header("X-Route-Rule", bestRoute.description());
            }
            return response;
        }

        if (method == HttpMethod.OPTIONS) {
            if (allowedMethodsForPath.isEmpty()) {
                allowedMethodsForPath.add("GET");
                allowedMethodsForPath.add("HEAD");
            }
            allowedMethodsForPath.add("OPTIONS");
            return HttpResponse.empty(HttpStatus.NO_CONTENT)
                    .header("Allow", String.join(", ", allowedMethodsForPath));
        }

        if (method == HttpMethod.GET || method == HttpMethod.HEAD) {
            HttpResponse staticResponse = staticFileHandler.handle(request);
            if (staticResponse.status() != HttpStatus.NOT_FOUND || allowedMethodsForPath.isEmpty()) {
                return staticResponse;
            }
        }

        if (!allowedMethodsForPath.isEmpty()) {
            allowedMethodsForPath.add("OPTIONS");
            return HttpResponse.errorJson(
                            HttpStatus.METHOD_NOT_ALLOWED,
                            "Method " + method + " not allowed for " + path)
                    .header("Allow", String.join(", ", allowedMethodsForPath));
        }

        return HttpResponse.errorJson(HttpStatus.NOT_FOUND, "No route found for " + path);
    }
}

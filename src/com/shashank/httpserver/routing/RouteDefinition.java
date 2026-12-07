package com.shashank.httpserver.routing;

import com.shashank.httpserver.http.HttpMethod;
import com.shashank.httpserver.http.HttpRequest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Route registration entry pairing an HTTP method, path pattern (exact or parameterized segments
 * such as {@code /api/items/{id}}), and optional {@link HeaderRule} predicates.
 */
public final class RouteDefinition {

    private final HttpMethod method;
    private final String pattern;
    private final String[] patternSegments;
    private final boolean exactPath;
    private final List<HeaderRule> headerRules;
    private final String description;
    private final RouteHandler handler;

    public RouteDefinition(
            HttpMethod method,
            String pattern,
            List<HeaderRule> headerRules,
            String description,
            RouteHandler handler) {
        this.method = method;
        this.pattern = pattern;
        this.patternSegments = splitSegments(pattern);
        this.exactPath = !pattern.contains("{");
        this.headerRules = headerRules == null ? List.of() : List.copyOf(headerRules);
        this.description = description;
        this.handler = handler;
    }

    public HttpMethod method() {
        return method;
    }

    public String pattern() {
        return pattern;
    }

    public List<HeaderRule> headerRules() {
        return headerRules;
    }

    public String description() {
        return description;
    }

    public RouteHandler handler() {
        return handler;
    }

    public Map<String, String> matchPath(String requestPath) {
        if (exactPath) {
            return pattern.equals(requestPath) ? Collections.emptyMap() : null;
        }
        String[] actualSegments = splitSegments(requestPath);
        if (actualSegments.length != patternSegments.length) {
            return null;
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (int i = 0; i < patternSegments.length; i++) {
            String expected = patternSegments[i];
            String actual = actualSegments[i];
            if (expected.startsWith("{") && expected.endsWith("}") && expected.length() > 2) {
                String paramName = expected.substring(1, expected.length() - 1);
                if (actual.isEmpty()) {
                    return null;
                }
                params.put(paramName, actual);
            } else if (!expected.equals(actual)) {
                return null;
            }
        }
        return params;
    }

    public boolean matchesHeaders(HttpRequest request) {
        for (HeaderRule rule : headerRules) {
            if (!rule.matches(request)) {
                return false;
            }
        }
        return true;
    }

    public int specificityScore() {
        return (headerRules.size() * 100) + (exactPath ? 10 : 0);
    }

    private static String[] splitSegments(String path) {
        if ("/".equals(path)) {
            return new String[0];
        }
        String trimmed = path.startsWith("/") ? path.substring(1) : path;
        return trimmed.isEmpty() ? new String[0] : trimmed.split("/", -1);
    }
}

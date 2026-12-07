package com.shashank.httpserver.routing;

import com.shashank.httpserver.http.HttpRequest;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Predicate matching request headers for dynamic route selection (content negotiation, API
 * versioning, or custom routing profiles).
 */
public final class HeaderRule {

    private final String description;
    private final Predicate<HttpRequest> predicate;

    private HeaderRule(String description, Predicate<HttpRequest> predicate) {
        this.description = description;
        this.predicate = predicate;
    }

    public static HeaderRule exact(String headerName, String expectedValue) {
        String normalizedHeader = headerName.toLowerCase(Locale.ROOT);
        return new HeaderRule(
                headerName + " == " + expectedValue,
                req -> {
                    String actual = req.header(normalizedHeader);
                    return actual != null && actual.equalsIgnoreCase(expectedValue);
                });
    }

    public static HeaderRule containsIgnoreCase(String headerName, String token) {
        String normalizedHeader = headerName.toLowerCase(Locale.ROOT);
        String needle = token.toLowerCase(Locale.ROOT);
        return new HeaderRule(
                headerName + " contains " + token,
                req -> {
                    String actual = req.header(normalizedHeader);
                    return actual != null && actual.toLowerCase(Locale.ROOT).contains(needle);
                });
    }

    public static HeaderRule present(String headerName) {
        String normalizedHeader = headerName.toLowerCase(Locale.ROOT);
        return new HeaderRule(
                headerName + " present",
                req -> {
                    String actual = req.header(normalizedHeader);
                    return actual != null && !actual.isEmpty();
                });
    }

    /**
     * Matches requests that explicitly negotiate JSON responses via {@code Accept: application/json}
     * (without preferring HTML) or {@code X-Response-Format: json}.
     */
    public static HeaderRule prefersJson() {
        return new HeaderRule(
                "Accept prefers application/json or X-Response-Format == json",
                req -> {
                    String format = req.header("x-response-format");
                    if (format != null && "json".equalsIgnoreCase(format)) {
                        return true;
                    }
                    String accept = req.header("accept");
                    if (accept == null) {
                        return false;
                    }
                    String lower = accept.toLowerCase(Locale.ROOT);
                    int jsonIdx = lower.indexOf("application/json");
                    if (jsonIdx < 0) {
                        return false;
                    }
                    int htmlIdx = lower.indexOf("text/html");
                    return htmlIdx < 0 || jsonIdx < htmlIdx;
                });
    }

    public boolean matches(HttpRequest request) {
        return predicate.test(request);
    }

    public String description() {
        return description;
    }
}

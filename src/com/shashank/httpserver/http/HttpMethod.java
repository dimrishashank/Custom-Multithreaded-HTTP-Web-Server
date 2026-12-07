package com.shashank.httpserver.http;

import java.util.Locale;

/**
 * Supported HTTP methods handled by the Core Java web server.
 */
public enum HttpMethod {
    GET,
    POST,
    HEAD,
    OPTIONS;

    public static final String ALLOW_ALL = "GET, POST, HEAD, OPTIONS";

    /**
     * Parses a raw HTTP method token into {@link HttpMethod}.
     *
     * @param token raw method token from the request line
     * @return matching {@link HttpMethod}, or {@code null} if syntactically valid but unsupported
     */
    public static HttpMethod fromToken(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        return switch (token.toUpperCase(Locale.ROOT)) {
            case "GET" -> GET;
            case "POST" -> POST;
            case "HEAD" -> HEAD;
            case "OPTIONS" -> OPTIONS;
            default -> null;
        };
    }

    /**
     * Validates RFC 9110 token syntax (`tchar+`) for HTTP method names.
     */
    public static boolean isValidToken(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        for (int i = 0; i < token.length(); i++) {
            if (!isTokenChar(token.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    static boolean isTokenChar(char c) {
        if (c >= '0' && c <= '9') return true;
        if (c >= 'A' && c <= 'Z') return true;
        if (c >= 'a' && c <= 'z') return true;
        return switch (c) {
            case '!', '#', '$', '%', '&', '\'', '*', '+', '-', '.', '^', '_', '`', '|', '~' -> true;
            default -> false;
        };
    }
}

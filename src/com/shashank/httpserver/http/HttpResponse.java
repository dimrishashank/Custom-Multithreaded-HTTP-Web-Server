package com.shashank.httpserver.http;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable-friendly HTTP response model carrying status code, headers, and byte payload.
 */
public final class HttpResponse {

    private final HttpStatus status;
    private final Map<String, String> headers;
    private final byte[] body;

    private HttpResponse(HttpStatus status, Map<String, String> headers, byte[] body) {
        this.status = status;
        this.headers = new LinkedHashMap<>(headers);
        this.body = body == null ? new byte[0] : body;
    }

    public static HttpResponse of(HttpStatus status, String contentType, byte[] body) {
        HttpResponse response = new HttpResponse(status, Collections.emptyMap(), body);
        if (contentType != null && !contentType.isEmpty()) {
            response.header("Content-Type", contentType);
        }
        return response;
    }

    public static HttpResponse text(HttpStatus status, String body) {
        return of(status, "text/plain; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    public static HttpResponse json(HttpStatus status, String jsonBody) {
        return of(status, "application/json; charset=utf-8", jsonBody.getBytes(StandardCharsets.UTF_8));
    }

    public static HttpResponse html(HttpStatus status, String htmlBody) {
        return of(status, "text/html; charset=utf-8", htmlBody.getBytes(StandardCharsets.UTF_8));
    }

    public static HttpResponse empty(HttpStatus status) {
        return new HttpResponse(status, Collections.emptyMap(), new byte[0]);
    }

    public static HttpResponse errorJson(HttpStatus status, String message) {
        String escaped = message == null ? "" : message.replace("\\", "\\\\").replace("\"", "\\\"");
        String json = "{\"status\":" + status.code()
                + ",\"error\":\"" + status.reasonPhrase()
                + "\",\"message\":\"" + escaped + "\"}";
        return json(status, json);
    }

    public HttpResponse header(String name, String value) {
        headers.put(name, value);
        return this;
    }

    public HttpResponse headers(Map<String, String> extraHeaders) {
        if (extraHeaders != null) {
            headers.putAll(extraHeaders);
        }
        return this;
    }

    public HttpStatus status() {
        return status;
    }

    public Map<String, String> headers() {
        return Collections.unmodifiableMap(headers);
    }

    public byte[] body() {
        return body;
    }
}

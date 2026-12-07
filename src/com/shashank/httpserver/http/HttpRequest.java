package com.shashank.httpserver.http;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable representation of a parsed RFC-compliant HTTP/1.0 or HTTP/1.1 request.
 */
public final class HttpRequest {

    private final HttpMethod method;
    private final String rawTarget;
    private final String path;
    private final String queryString;
    private final String httpVersion;
    private final Map<String, List<String>> headers;
    private final Map<String, List<String>> queryParams;
    private final Map<String, List<String>> formParams;
    private final byte[] body;
    private final boolean keepAlive;

    public HttpRequest(
            HttpMethod method,
            String rawTarget,
            String path,
            String queryString,
            String httpVersion,
            Map<String, List<String>> headers,
            Map<String, List<String>> queryParams,
            Map<String, List<String>> formParams,
            byte[] body,
            boolean keepAlive) {
        this.method = method;
        this.rawTarget = rawTarget;
        this.path = path;
        this.queryString = queryString;
        this.httpVersion = httpVersion;
        this.headers = Collections.unmodifiableMap(headers);
        this.queryParams = Collections.unmodifiableMap(queryParams);
        this.formParams = Collections.unmodifiableMap(formParams);
        this.body = body;
        this.keepAlive = keepAlive;
    }

    public HttpMethod method() {
        return method;
    }

    public String rawTarget() {
        return rawTarget;
    }

    public String path() {
        return path;
    }

    public String queryString() {
        return queryString;
    }

    public String httpVersion() {
        return httpVersion;
    }

    public Map<String, List<String>> headers() {
        return headers;
    }

    /**
     * Case-insensitive header lookup returning the first value if present.
     */
    public String header(String name) {
        if (name == null) {
            return null;
        }
        List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
        return (values == null || values.isEmpty()) ? null : values.get(0);
    }

    public List<String> headerValues(String name) {
        if (name == null) {
            return List.of();
        }
        List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
        return values == null ? List.of() : values;
    }

    public Map<String, List<String>> queryParams() {
        return queryParams;
    }

    public String queryParam(String name) {
        List<String> values = queryParams.get(name);
        return (values == null || values.isEmpty()) ? null : values.get(0);
    }

    public Map<String, List<String>> formParams() {
        return formParams;
    }

    public String formParam(String name) {
        List<String> values = formParams.get(name);
        return (values == null || values.isEmpty()) ? null : values.get(0);
    }

    public byte[] body() {
        return body;
    }

    public String bodyAsUtf8() {
        return new String(body, StandardCharsets.UTF_8);
    }

    public boolean keepAlive() {
        return keepAlive;
    }
}

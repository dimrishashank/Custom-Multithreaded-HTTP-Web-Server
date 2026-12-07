package com.shashank.httpserver.http;

import java.util.Collections;
import java.util.Map;

/**
 * Checked exception carrying the exact HTTP status code and optional response headers when an
 * incoming HTTP/1.1 request violates protocol syntax or limits.
 */
public final class HttpParseException extends Exception {

    private static final long serialVersionUID = 1L;

    private final HttpStatus status;
    private final Map<String, String> headers;

    public HttpParseException(HttpStatus status, String message) {
        this(status, message, Collections.emptyMap());
    }

    public HttpParseException(HttpStatus status, String message, Map<String, String> headers) {
        super(message);
        this.status = status;
        this.headers = headers;
    }

    public HttpStatus status() {
        return status;
    }

    public Map<String, String> headers() {
        return headers;
    }
}

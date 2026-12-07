package com.shashank.httpserver.http;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * Serializes {@link HttpResponse} instances into RFC-compliant HTTP/1.1 wire messages with minimal
 * buffer copies and proper handling of bodyless status codes and HEAD requests.
 */
public final class HttpResponseWriter {

    private static final String SERVER_SIGNATURE = "Shashank-HTTP-Core/1.0 (Java)";
    private static final DateTimeFormatter RFC_1123 = DateTimeFormatter.RFC_1123_DATE_TIME;

    private HttpResponseWriter() {}

    public static void write(
            OutputStream out,
            HttpResponse response,
            HttpMethod requestMethod,
            boolean keepAlive,
            int keepAliveTimeoutSeconds,
            int keepAliveMaxRequests)
            throws IOException {
        HttpStatus status = response.status();
        byte[] body = response.body();
        boolean bodylessStatus = status == HttpStatus.NO_CONTENT || status == HttpStatus.NOT_MODIFIED;
        boolean suppressBody = bodylessStatus || requestMethod == HttpMethod.HEAD;

        StringBuilder sb = new StringBuilder(256);
        sb.append("HTTP/1.1 ").append(status.code()).append(' ').append(status.reasonPhrase()).append("\r\n");
        sb.append("Date: ").append(RFC_1123.format(ZonedDateTime.now(ZoneOffset.UTC))).append("\r\n");
        sb.append("Server: ").append(SERVER_SIGNATURE).append("\r\n");
        sb.append("X-Content-Type-Options: nosniff\r\n");

        boolean hasContentLength = false;
        boolean hasConnection = false;
        for (Map.Entry<String, String> entry : response.headers().entrySet()) {
            String key = entry.getKey();
            String val = entry.getValue();
            if ("Content-Length".equalsIgnoreCase(key)) {
                hasContentLength = true;
            } else if ("Connection".equalsIgnoreCase(key)) {
                hasConnection = true;
            }
            sb.append(key).append(": ").append(val).append("\r\n");
        }

        if (!hasContentLength && !bodylessStatus) {
            sb.append("Content-Length: ").append(body.length).append("\r\n");
        }

        if (!hasConnection) {
            if (keepAlive) {
                sb.append("Connection: keep-alive\r\n");
                sb.append("Keep-Alive: timeout=")
                        .append(keepAliveTimeoutSeconds)
                        .append(", max=")
                        .append(keepAliveMaxRequests)
                        .append("\r\n");
            } else {
                sb.append("Connection: close\r\n");
            }
        }

        sb.append("\r\n");
        byte[] headerBytes = sb.toString().getBytes(StandardCharsets.ISO_8859_1);

        if (suppressBody || body.length == 0) {
            out.write(headerBytes);
            out.flush();
            return;
        }

        if (body.length <= 32 * 1024) {
            ByteArrayOutputStream frame = new ByteArrayOutputStream(headerBytes.length + body.length);
            frame.write(headerBytes);
            frame.write(body);
            out.write(frame.toByteArray());
        } else {
            out.write(headerBytes);
            out.write(body);
        }
        out.flush();
    }
}

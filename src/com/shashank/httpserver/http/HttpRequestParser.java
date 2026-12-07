package com.shashank.httpserver.http;

import com.shashank.httpserver.config.ServerConfig;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * RFC 9110 / RFC 9112 compliant HTTP/1.0 and HTTP/1.1 request parser reading directly from raw
 * socket byte streams without over-buffering past header boundaries.
 */
public final class HttpRequestParser {

    private static final int MAX_REQUEST_LINE_BYTES = 8192;

    private HttpRequestParser() {}

    /**
     * Parses the next HTTP request from the stream.
     *
     * @return parsed {@link HttpRequest}, or {@code null} if the client closed the connection cleanly
     *     at a request boundary
     */
    public static HttpRequest parse(InputStream in, ServerConfig config)
            throws IOException, HttpParseException {
        int[] headerBudget = new int[] {config.maxHeaderBytes()};

        String requestLine = readRequestLine(in, headerBudget);
        if (requestLine == null) {
            return null;
        }

        String[] parts = splitRequestLine(requestLine);
        HttpMethod method = parseMethod(parts[0]);
        TargetComponents target = parseTarget(parts[1]);
        String version = parseHttpVersion(parts[2]);

        Map<String, List<String>> headers = readHeaders(in, headerBudget);
        validateHostHeader(version, headers);

        boolean keepAlive = resolveKeepAlive(version, headers);
        byte[] body = readBody(in, headers, config.maxBodyBytes());
        Map<String, List<String>> formParams = parseFormBodyIfApplicable(headers, body);

        return new HttpRequest(
                method,
                parts[1],
                target.path,
                target.queryString,
                version,
                headers,
                target.queryParams,
                formParams,
                body,
                keepAlive);
    }

    private static String readRequestLine(InputStream in, int[] headerBudget)
            throws IOException, HttpParseException {
        String line = readHeaderLine(in, headerBudget, true);
        if (line == null) {
            return null;
        }
        // RFC 9112 §2.2: ignore at most one leading CRLF prior to request-line
        if (line.isEmpty()) {
            line = readHeaderLine(in, headerBudget, true);
        }
        if (line == null) {
            return null;
        }
        if (line.isEmpty()) {
            throw new HttpParseException(HttpStatus.BAD_REQUEST, "Empty HTTP request line");
        }
        return line;
    }

    private static String[] splitRequestLine(String requestLine) throws HttpParseException {
        if (requestLine.length() > MAX_REQUEST_LINE_BYTES) {
            throw new HttpParseException(HttpStatus.URI_TOO_LONG, "Request line exceeds limit");
        }
        int firstSpace = requestLine.indexOf(' ');
        int secondSpace = firstSpace >= 0 ? requestLine.indexOf(' ', firstSpace + 1) : -1;
        if (firstSpace <= 0 || secondSpace <= firstSpace + 1) {
            throw new HttpParseException(HttpStatus.BAD_REQUEST, "Malformed request line");
        }
        if (requestLine.indexOf(' ', secondSpace + 1) >= 0) {
            throw new HttpParseException(HttpStatus.BAD_REQUEST, "Unexpected whitespace in request line");
        }
        String method = requestLine.substring(0, firstSpace);
        String target = requestLine.substring(firstSpace + 1, secondSpace);
        String version = requestLine.substring(secondSpace + 1);
        if (version.isEmpty()) {
            throw new HttpParseException(HttpStatus.BAD_REQUEST, "Missing HTTP version");
        }
        return new String[] {method, target, version};
    }

    private static HttpMethod parseMethod(String token) throws HttpParseException {
        if (!HttpMethod.isValidToken(token)) {
            throw new HttpParseException(HttpStatus.BAD_REQUEST, "Invalid HTTP method token");
        }
        HttpMethod method = HttpMethod.fromToken(token);
        if (method == null) {
            throw new HttpParseException(
                    HttpStatus.METHOD_NOT_ALLOWED,
                    "Unsupported HTTP method: " + token,
                    Map.of("Allow", HttpMethod.ALLOW_ALL));
        }
        return method;
    }

    private static String parseHttpVersion(String version) throws HttpParseException {
        if ("HTTP/1.1".equals(version) || "HTTP/1.0".equals(version)) {
            return version;
        }
        if (version.startsWith("HTTP/") && version.length() >= 8) {
            throw new HttpParseException(
                    HttpStatus.HTTP_VERSION_NOT_SUPPORTED, "Unsupported HTTP version: " + version);
        }
        throw new HttpParseException(HttpStatus.BAD_REQUEST, "Malformed HTTP version: " + version);
    }

    private static TargetComponents parseTarget(String rawTarget) throws HttpParseException {
        if (rawTarget.length() > MAX_REQUEST_LINE_BYTES) {
            throw new HttpParseException(HttpStatus.URI_TOO_LONG, "Request target exceeds 8192 bytes");
        }
        if ("*".equals(rawTarget)) {
            return new TargetComponents("*", "", Map.of());
        }

        String pathAndQuery = rawTarget;
        if (rawTarget.startsWith("http://") || rawTarget.startsWith("https://")) {
            try {
                URI uri = URI.create(rawTarget);
                String rawPath = uri.getRawPath();
                String rawQuery = uri.getRawQuery();
                pathAndQuery = (rawPath == null || rawPath.isEmpty() ? "/" : rawPath)
                        + (rawQuery != null ? "?" + rawQuery : "");
            } catch (IllegalArgumentException ex) {
                throw new HttpParseException(HttpStatus.BAD_REQUEST, "Invalid absolute-form URI");
            }
        }

        if (!pathAndQuery.startsWith("/")) {
            throw new HttpParseException(HttpStatus.BAD_REQUEST, "Request target must start with '/'");
        }

        int qIdx = pathAndQuery.indexOf('?');
        String rawPath = qIdx >= 0 ? pathAndQuery.substring(0, qIdx) : pathAndQuery;
        String rawQuery = qIdx >= 0 ? pathAndQuery.substring(qIdx + 1) : "";

        String decodedPath = decodeUrlComponent(rawPath, false);
        if (decodedPath.indexOf('\0') >= 0) {
            throw new HttpParseException(HttpStatus.BAD_REQUEST, "Null byte in request path");
        }

        Map<String, List<String>> queryParams = parseUrlEncodedParams(rawQuery);
        return new TargetComponents(decodedPath, rawQuery, queryParams);
    }

    private static Map<String, List<String>> readHeaders(InputStream in, int[] headerBudget)
            throws IOException, HttpParseException {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        while (true) {
            String line = readHeaderLine(in, headerBudget, false);
            if (line == null) {
                throw new HttpParseException(HttpStatus.BAD_REQUEST, "Unexpected EOF while reading headers");
            }
            if (line.isEmpty()) {
                return headers;
            }
            int colonIdx = line.indexOf(':');
            if (colonIdx <= 0) {
                throw new HttpParseException(HttpStatus.BAD_REQUEST, "Malformed header line");
            }
            String fieldName = line.substring(0, colonIdx);
            if (!HttpMethod.isValidToken(fieldName)) {
                throw new HttpParseException(HttpStatus.BAD_REQUEST, "Invalid header name");
            }
            String fieldValue = trimOptionalWhitespace(line.substring(colonIdx + 1));
            String normalizedName = fieldName.toLowerCase(Locale.ROOT);
            headers.computeIfAbsent(normalizedName, ignored -> new ArrayList<>(1)).add(fieldValue);
        }
    }

    private static void validateHostHeader(String version, Map<String, List<String>> headers)
            throws HttpParseException {
        List<String> hostHeaders = headers.get("host");
        if ("HTTP/1.1".equals(version)) {
            if (hostHeaders == null || hostHeaders.size() != 1 || hostHeaders.get(0).isEmpty()) {
                throw new HttpParseException(
                        HttpStatus.BAD_REQUEST, "HTTP/1.1 requires exactly one non-empty Host header");
            }
        } else if (hostHeaders != null && hostHeaders.size() > 1) {
            throw new HttpParseException(HttpStatus.BAD_REQUEST, "Multiple Host headers are invalid");
        }
    }

    private static boolean resolveKeepAlive(String version, Map<String, List<String>> headers) {
        List<String> connectionValues = headers.get("connection");
        boolean hasClose = false;
        boolean hasKeepAlive = false;
        if (connectionValues != null) {
            for (String raw : connectionValues) {
                for (String token : raw.split(",")) {
                    String normalized = token.trim().toLowerCase(Locale.ROOT);
                    if ("close".equals(normalized)) {
                        hasClose = true;
                    } else if ("keep-alive".equals(normalized)) {
                        hasKeepAlive = true;
                    }
                }
            }
        }
        if (hasClose) {
            return false;
        }
        return "HTTP/1.1".equals(version) || hasKeepAlive;
    }

    private static byte[] readBody(
            InputStream in, Map<String, List<String>> headers, int maxBodyBytes)
            throws IOException, HttpParseException {
        List<String> transferEncoding = headers.get("transfer-encoding");
        List<String> contentLength = headers.get("content-length");

        if (transferEncoding != null && !transferEncoding.isEmpty()) {
            if (contentLength != null) {
                throw new HttpParseException(
                        HttpStatus.BAD_REQUEST,
                        "Ambiguous framing: Transfer-Encoding and Content-Length cannot both be sent");
            }
            return readChunkedBody(in, transferEncoding, maxBodyBytes);
        }

        if (contentLength == null || contentLength.isEmpty()) {
            return new byte[0];
        }

        int parsedLength = parseUniformContentLength(contentLength, maxBodyBytes);
        if (parsedLength == 0) {
            return new byte[0];
        }

        byte[] buffer = new byte[parsedLength];
        int offset = 0;
        while (offset < parsedLength) {
            int read = in.read(buffer, offset, parsedLength - offset);
            if (read < 0) {
                throw new HttpParseException(
                        HttpStatus.BAD_REQUEST, "Unexpected EOF before receiving full Content-Length");
            }
            offset += read;
        }
        return buffer;
    }

    private static int parseUniformContentLength(List<String> values, int maxBodyBytes)
            throws HttpParseException {
        long resolved = -1;
        for (String value : values) {
            for (String part : value.split(",")) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) {
                    throw new HttpParseException(HttpStatus.BAD_REQUEST, "Empty Content-Length");
                }
                long parsed;
                try {
                    parsed = Long.parseLong(trimmed);
                } catch (NumberFormatException ex) {
                    throw new HttpParseException(HttpStatus.BAD_REQUEST, "Invalid Content-Length");
                }
                if (parsed < 0) {
                    throw new HttpParseException(HttpStatus.BAD_REQUEST, "Negative Content-Length");
                }
                if (resolved < 0) {
                    resolved = parsed;
                } else if (resolved != parsed) {
                    throw new HttpParseException(
                            HttpStatus.BAD_REQUEST, "Conflicting Content-Length headers");
                }
            }
        }
        if (resolved > maxBodyBytes) {
            throw new HttpParseException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "Request payload exceeds max allowed bytes (" + maxBodyBytes + ")");
        }
        return (int) resolved;
    }

    private static byte[] readChunkedBody(
            InputStream in, List<String> encodings, int maxBodyBytes)
            throws IOException, HttpParseException {
        String lastEncoding = encodings.get(encodings.size() - 1).trim().toLowerCase(Locale.ROOT);
        if (!"chunked".equals(lastEncoding)) {
            throw new HttpParseException(
                    HttpStatus.NOT_IMPLEMENTED, "Unsupported Transfer-Encoding: " + lastEncoding);
        }

        ByteArrayOutputStream bodyOut = new ByteArrayOutputStream();
        int[] lineBudget = new int[] {4096};
        while (true) {
            lineBudget[0] = 4096;
            String sizeLine = readHeaderLine(in, lineBudget, false);
            if (sizeLine == null) {
                throw new HttpParseException(HttpStatus.BAD_REQUEST, "Truncated chunked body");
            }
            int semiIdx = sizeLine.indexOf(';');
            String hex = (semiIdx >= 0 ? sizeLine.substring(0, semiIdx) : sizeLine).trim();
            int chunkSize;
            try {
                chunkSize = Integer.parseInt(hex, 16);
            } catch (NumberFormatException ex) {
                throw new HttpParseException(HttpStatus.BAD_REQUEST, "Invalid chunk size: " + hex);
            }
            if (chunkSize < 0) {
                throw new HttpParseException(HttpStatus.BAD_REQUEST, "Negative chunk size");
            }
            if (chunkSize == 0) {
                // Consume optional trailer lines until empty line
                while (true) {
                    lineBudget[0] = 4096;
                    String trailer = readHeaderLine(in, lineBudget, false);
                    if (trailer == null) {
                        throw new HttpParseException(HttpStatus.BAD_REQUEST, "Unterminated chunk trailers");
                    }
                    if (trailer.isEmpty()) {
                        return bodyOut.toByteArray();
                    }
                }
            }
            if (bodyOut.size() + chunkSize > maxBodyBytes) {
                throw new HttpParseException(
                        HttpStatus.PAYLOAD_TOO_LARGE, "Chunked payload exceeds max body limit");
            }

            byte[] chunk = new byte[chunkSize];
            int offset = 0;
            while (offset < chunkSize) {
                int read = in.read(chunk, offset, chunkSize - offset);
                if (read < 0) {
                    throw new HttpParseException(HttpStatus.BAD_REQUEST, "Truncated chunk data");
                }
                offset += read;
            }
            bodyOut.write(chunk);

            // Expect CRLF after chunk payload
            int b1 = in.read();
            if (b1 == '\r') {
                int b2 = in.read();
                if (b2 != '\n') {
                    throw new HttpParseException(HttpStatus.BAD_REQUEST, "Malformed chunk terminator");
                }
            } else if (b1 != '\n') {
                throw new HttpParseException(HttpStatus.BAD_REQUEST, "Missing chunk terminator");
            }
        }
    }

    private static Map<String, List<String>> parseFormBodyIfApplicable(
            Map<String, List<String>> headers, byte[] body) throws HttpParseException {
        if (body.length == 0) {
            return Map.of();
        }
        List<String> contentTypes = headers.get("content-type");
        if (contentTypes == null || contentTypes.isEmpty()) {
            return Map.of();
        }
        String ct = contentTypes.get(0).toLowerCase(Locale.ROOT);
        if (!ct.startsWith("application/x-www-form-urlencoded")) {
            return Map.of();
        }
        return parseUrlEncodedParams(new String(body, StandardCharsets.UTF_8));
    }

    static Map<String, List<String>> parseUrlEncodedParams(String raw) throws HttpParseException {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> params = new LinkedHashMap<>();
        int start = 0;
        while (start <= raw.length()) {
            int amp = raw.indexOf('&', start);
            String pair = amp >= 0 ? raw.substring(start, amp) : raw.substring(start);
            if (!pair.isEmpty()) {
                int eq = pair.indexOf('=');
                String key = decodeUrlComponent(eq >= 0 ? pair.substring(0, eq) : pair, true);
                String val = eq >= 0 ? decodeUrlComponent(pair.substring(eq + 1), true) : "";
                params.computeIfAbsent(key, ignored -> new ArrayList<>(1)).add(val);
            }
            if (amp < 0) {
                break;
            }
            start = amp + 1;
        }
        return params;
    }

    static String decodeUrlComponent(String raw, boolean plusAsSpace) throws HttpParseException {
        if (raw.indexOf('%') < 0 && (!plusAsSpace || raw.indexOf('+') < 0)) {
            return raw;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (plusAsSpace && c == '+') {
                out.write(' ');
            } else if (c == '%') {
                if (i + 2 >= raw.length()) {
                    throw new HttpParseException(HttpStatus.BAD_REQUEST, "Incomplete percent encoding");
                }
                int hi = Character.digit(raw.charAt(i + 1), 16);
                int lo = Character.digit(raw.charAt(i + 2), 16);
                if (hi < 0 || lo < 0) {
                    throw new HttpParseException(HttpStatus.BAD_REQUEST, "Invalid percent encoding");
                }
                out.write((hi << 4) | lo);
                i += 2;
            } else {
                byte[] utf8 = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                out.writeBytes(utf8);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static String readHeaderLine(
            InputStream in, int[] remainingBudget, boolean allowCleanEof)
            throws IOException, HttpParseException {
        ByteArrayOutputStream lineBytes = new ByteArrayOutputStream(128);
        while (true) {
            int b = in.read();
            if (b < 0) {
                if (allowCleanEof && lineBytes.size() == 0) {
                    return null;
                }
                if (lineBytes.size() > 0) {
                    throw new HttpParseException(
                            HttpStatus.BAD_REQUEST, "Truncated HTTP line before EOF");
                }
                return null;
            }
            remainingBudget[0]--;
            if (remainingBudget[0] < 0) {
                throw new HttpParseException(
                        HttpStatus.REQUEST_HEADER_FIELDS_TOO_LARGE,
                        "HTTP header section exceeds maximum byte budget");
            }
            if (b == '\n') {
                byte[] raw = lineBytes.toByteArray();
                int len = raw.length;
                if (len > 0 && raw[len - 1] == '\r') {
                    len--;
                }
                return new String(raw, 0, len, StandardCharsets.ISO_8859_1);
            }
            lineBytes.write(b);
        }
    }

    private static String trimOptionalWhitespace(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && (value.charAt(start) == ' ' || value.charAt(start) == '\t')) {
            start++;
        }
        while (end > start && (value.charAt(end - 1) == ' ' || value.charAt(end - 1) == '\t')) {
            end--;
        }
        return value.substring(start, end);
    }

    private record TargetComponents(
            String path, String queryString, Map<String, List<String>> queryParams) {}
}

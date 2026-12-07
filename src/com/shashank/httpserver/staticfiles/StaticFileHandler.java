package com.shashank.httpserver.staticfiles;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.http.HttpRequest;
import com.shashank.httpserver.http.HttpResponse;
import com.shashank.httpserver.http.HttpStatus;
import com.shashank.httpserver.metrics.ServerMetrics;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Serves static files from the configured document root with canonical path traversal prevention,
 * optional in-memory caching, ETag conditional validation (304 Not Modified), and gzip encoding.
 */
public final class StaticFileHandler {

    private final Path canonicalRoot;
    private final boolean cacheEnabled;
    private final StaticFileCache cache;
    private final ServerMetrics metrics;

    public StaticFileHandler(ServerConfig config, ServerMetrics metrics) {
        Path root = config.staticRoot().toAbsolutePath().normalize();
        Path resolved;
        try {
            resolved = Files.exists(root) ? root.toRealPath() : root;
        } catch (IOException ex) {
            resolved = root;
        }
        this.canonicalRoot = resolved;
        this.cacheEnabled = config.cacheEnabled();
        this.cache = new StaticFileCache(config.cacheMaxEntries(), config.cacheMaxFileBytes());
        this.metrics = metrics;
    }

    public HttpResponse handle(HttpRequest request) {
        String requestPath = request.path();
        if (requestPath == null || requestPath.isEmpty() || "*".equals(requestPath)) {
            return HttpResponse.errorJson(HttpStatus.NOT_FOUND, "Resource not found");
        }

        if (containsTraversalSegment(requestPath)) {
            return HttpResponse.errorJson(HttpStatus.FORBIDDEN, "Path traversal is forbidden");
        }

        String relative = requestPath.startsWith("/") ? requestPath.substring(1) : requestPath;
        if (relative.isEmpty() || relative.endsWith("/")) {
            relative = relative + "index.html";
        }

        Path candidate = canonicalRoot.resolve(relative).normalize();
        if (!candidate.startsWith(canonicalRoot)) {
            return HttpResponse.errorJson(HttpStatus.FORBIDDEN, "Access outside document root is forbidden");
        }

        if (Files.isDirectory(candidate)) {
            candidate = candidate.resolve("index.html").normalize();
        }

        if (!Files.exists(candidate) || !Files.isRegularFile(candidate)) {
            return HttpResponse.errorJson(HttpStatus.NOT_FOUND, "Static resource not found: " + requestPath);
        }

        try {
            Path realFile = candidate.toRealPath();
            if (!realFile.startsWith(canonicalRoot)) {
                return HttpResponse.errorJson(HttpStatus.FORBIDDEN, "Symlink escape is forbidden");
            }

            long lastModified = Files.getLastModifiedTime(realFile).toMillis();
            long size = Files.size(realFile);

            CachedAsset asset;
            String cacheHeader;
            if (cacheEnabled) {
                asset = cache.getIfFresh(realFile, lastModified);
                if (asset != null) {
                    metrics.onCacheHit();
                    cacheHeader = "HIT";
                } else {
                    metrics.onCacheMiss();
                    asset = cache.loadAndCache(realFile, lastModified, size);
                    cacheHeader = "MISS";
                }
            } else {
                metrics.onCacheBypass();
                asset = StaticFileCache.readFromDisk(realFile, lastModified);
                cacheHeader = "BYPASS";
            }

            String ifNoneMatch = request.header("if-none-match");
            if (ifNoneMatch != null && eTagMatches(ifNoneMatch, asset.eTag())) {
                return HttpResponse.empty(HttpStatus.NOT_MODIFIED)
                        .header("ETag", asset.eTag())
                        .header("Cache-Control", "public, max-age=60")
                        .header("X-Cache", cacheHeader);
            }

            String acceptEncoding = request.header("accept-encoding");
            boolean clientAcceptsGzip = acceptEncoding != null
                    && acceptEncoding.toLowerCase(Locale.ROOT).contains("gzip");

            if (clientAcceptsGzip && asset.gzipBytes() != null) {
                return HttpResponse.of(HttpStatus.OK, asset.contentType(), asset.gzipBytes())
                        .header("Content-Encoding", "gzip")
                        .header("Vary", "Accept-Encoding")
                        .header("ETag", asset.eTag())
                        .header("Cache-Control", "public, max-age=60")
                        .header("X-Cache", cacheHeader);
            }

            return HttpResponse.of(HttpStatus.OK, asset.contentType(), asset.rawBytes())
                    .header("Vary", "Accept-Encoding")
                    .header("ETag", asset.eTag())
                    .header("Cache-Control", "public, max-age=60")
                    .header("X-Cache", cacheHeader);
        } catch (IOException ex) {
            return HttpResponse.errorJson(
                    HttpStatus.INTERNAL_SERVER_ERROR, "Failed to read static asset: " + ex.getMessage());
        }
    }

    public int cacheEntryCount() {
        return cache.size();
    }

    private static boolean containsTraversalSegment(String path) {
        String normalizedSlashes = path.replace('\\', '/');
        for (String segment : normalizedSlashes.split("/")) {
            if ("..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static boolean eTagMatches(String headerValue, String assetETag) {
        if ("*".equals(headerValue.trim())) {
            return true;
        }
        for (String part : headerValue.split(",")) {
            if (part.trim().equals(assetETag)) {
                return true;
            }
        }
        return false;
    }
}

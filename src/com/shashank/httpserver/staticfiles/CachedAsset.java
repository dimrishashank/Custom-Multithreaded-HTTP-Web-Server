package com.shashank.httpserver.staticfiles;

/**
 * Immutable cached representation of a static asset, holding raw bytes, optional pre-compressed
 * gzip payload, MIME type, weak ETag, and modification timestamp.
 */
public record CachedAsset(
        byte[] rawBytes,
        byte[] gzipBytes,
        String contentType,
        String eTag,
        long lastModifiedMillis) {}

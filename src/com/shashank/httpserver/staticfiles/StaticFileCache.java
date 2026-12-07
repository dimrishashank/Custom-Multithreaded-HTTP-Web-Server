package com.shashank.httpserver.staticfiles;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.zip.GZIPOutputStream;

/**
 * Lock-free-read in-memory static asset cache storing raw and pre-gzipped payloads with bounded
 * capacity and file-modification invalidation.
 */
public final class StaticFileCache {

    private final int maxEntries;
    private final int maxFileBytes;
    private final ConcurrentHashMap<Path, CachedAsset> cache = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Path> insertionOrder = new ConcurrentLinkedQueue<>();

    public StaticFileCache(int maxEntries, int maxFileBytes) {
        this.maxEntries = Math.max(1, maxEntries);
        this.maxFileBytes = Math.max(1024, maxFileBytes);
    }

    public CachedAsset getIfFresh(Path canonicalPath, long diskLastModifiedMillis) {
        CachedAsset asset = cache.get(canonicalPath);
        if (asset == null) {
            return null;
        }
        if (asset.lastModifiedMillis() != diskLastModifiedMillis) {
            cache.remove(canonicalPath, asset);
            return null;
        }
        return asset;
    }

    public CachedAsset loadAndCache(Path canonicalPath, long diskLastModifiedMillis, long size)
            throws IOException {
        CachedAsset asset = readFromDisk(canonicalPath, diskLastModifiedMillis);
        if (size <= maxFileBytes) {
            CachedAsset previous = cache.put(canonicalPath, asset);
            if (previous == null) {
                insertionOrder.offer(canonicalPath);
                evictIfNeeded();
            }
        }
        return asset;
    }

    public static CachedAsset readFromDisk(Path canonicalPath, long diskLastModifiedMillis)
            throws IOException {
        byte[] rawBytes = Files.readAllBytes(canonicalPath);
        String contentType = MimeTypes.resolve(canonicalPath.getFileName().toString());
        String eTag = "W/\"" + rawBytes.length + "-" + diskLastModifiedMillis + "\"";
        byte[] gzipBytes = null;
        if (rawBytes.length >= 256 && MimeTypes.isCompressible(contentType)) {
            byte[] compressed = gzip(rawBytes);
            if (compressed.length < rawBytes.length) {
                gzipBytes = compressed;
            }
        }
        return new CachedAsset(rawBytes, gzipBytes, contentType, eTag, diskLastModifiedMillis);
    }

    private void evictIfNeeded() {
        while (cache.size() > maxEntries) {
            Path oldest = insertionOrder.poll();
            if (oldest == null) {
                break;
            }
            cache.remove(oldest);
        }
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(raw.length / 2);
        try (GZIPOutputStream gzipOut = new GZIPOutputStream(baos)) {
            gzipOut.write(raw);
        }
        return baos.toByteArray();
    }

    public int size() {
        return cache.size();
    }
}

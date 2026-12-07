package com.shashank.httpserver.metrics;

import com.shashank.httpserver.http.HttpMethod;
import com.shashank.httpserver.http.HttpStatus;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Lock-free runtime telemetry collector for connections, HTTP request outcomes, cache efficiency,
 * response latency, and thread pool saturation.
 */
public final class ServerMetrics {

    private final long startedAtMillis = System.currentTimeMillis();
    private final LongAdder acceptedConnections = new LongAdder();
    private final LongAdder rejectedConnections = new LongAdder();
    private final AtomicInteger activeConnections = new AtomicInteger();
    private final AtomicInteger peakActiveConnections = new AtomicInteger();

    private final LongAdder totalRequests = new LongAdder();
    private final LongAdder getRequests = new LongAdder();
    private final LongAdder postRequests = new LongAdder();
    private final LongAdder headRequests = new LongAdder();
    private final LongAdder otherRequests = new LongAdder();

    private final LongAdder status2xx = new LongAdder();
    private final LongAdder status3xx = new LongAdder();
    private final LongAdder status4xx = new LongAdder();
    private final LongAdder status5xx = new LongAdder();

    private final LongAdder cacheHits = new LongAdder();
    private final LongAdder cacheMisses = new LongAdder();
    private final LongAdder cacheBypasses = new LongAdder();

    private final LongAdder totalLatencyNanos = new LongAdder();
    private final AtomicLong maxLatencyNanos = new AtomicLong();

    private volatile ThreadPoolExecutor threadPoolRef;

    public void attachThreadPool(ThreadPoolExecutor pool) {
        this.threadPoolRef = pool;
    }

    public void onConnectionOpened() {
        acceptedConnections.increment();
        int current = activeConnections.incrementAndGet();
        peakActiveConnections.accumulateAndGet(current, Math::max);
    }

    public void onConnectionClosed() {
        activeConnections.decrementAndGet();
    }

    public void onConnectionRejected() {
        rejectedConnections.increment();
    }

    public void onRequestCompleted(HttpMethod method, HttpStatus status, long durationNanos) {
        totalRequests.increment();
        if (method != null) {
            switch (method) {
                case GET -> getRequests.increment();
                case POST -> postRequests.increment();
                case HEAD -> headRequests.increment();
                default -> otherRequests.increment();
            }
        }
        switch (status.category()) {
            case 2 -> status2xx.increment();
            case 3 -> status3xx.increment();
            case 4 -> status4xx.increment();
            case 5 -> status5xx.increment();
            default -> {}
        }
        totalLatencyNanos.add(durationNanos);
        maxLatencyNanos.accumulateAndGet(durationNanos, Math::max);
    }

    public void onCacheHit() {
        cacheHits.increment();
    }

    public void onCacheMiss() {
        cacheMisses.increment();
    }

    public void onCacheBypass() {
        cacheBypasses.increment();
    }

    public long uptimeMillis() {
        return Math.max(0L, System.currentTimeMillis() - startedAtMillis);
    }

    public long acceptedConnections() {
        return acceptedConnections.sum();
    }

    public long rejectedConnections() {
        return rejectedConnections.sum();
    }

    public int activeConnections() {
        return activeConnections.get();
    }

    public int peakActiveConnections() {
        return peakActiveConnections.get();
    }

    public long totalRequests() {
        return totalRequests.sum();
    }

    public long getRequests() {
        return getRequests.sum();
    }

    public long postRequests() {
        return postRequests.sum();
    }

    public long headRequests() {
        return headRequests.sum();
    }

    public long otherRequests() {
        return otherRequests.sum();
    }

    public long status2xx() {
        return status2xx.sum();
    }

    public long status3xx() {
        return status3xx.sum();
    }

    public long status4xx() {
        return status4xx.sum();
    }

    public long status5xx() {
        return status5xx.sum();
    }

    public long cacheHits() {
        return cacheHits.sum();
    }

    public long cacheMisses() {
        return cacheMisses.sum();
    }

    public long cacheBypasses() {
        return cacheBypasses.sum();
    }

    public double averageLatencyMs() {
        long count = totalRequests.sum();
        if (count == 0) {
            return 0.0;
        }
        return (totalLatencyNanos.sum() / (double) count) / 1_000_000.0;
    }

    public double maxLatencyMs() {
        return maxLatencyNanos.get() / 1_000_000.0;
    }

    public PoolSnapshot threadPoolSnapshot() {
        ThreadPoolExecutor pool = this.threadPoolRef;
        if (pool == null) {
            return new PoolSnapshot(0, 0, 0, 0, 0L);
        }
        return new PoolSnapshot(
                pool.getActiveCount(),
                pool.getPoolSize(),
                pool.getLargestPoolSize(),
                pool.getQueue().size(),
                pool.getCompletedTaskCount());
    }

    public record PoolSnapshot(
            int activeThreads,
            int currentPoolSize,
            int largestPoolSize,
            int queuedTasks,
            long completedTasks) {}
}

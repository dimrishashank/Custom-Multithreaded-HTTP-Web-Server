package com.shashank.httpserver.server;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.metrics.ServerMetrics;
import java.io.IOException;

/**
 * Common lifecycle contract shared by the ThreadPool HTTP server and its single-threaded /
 * thread-per-request comparison baselines.
 */
public interface HttpServerLifecycle extends AutoCloseable {

    void start() throws IOException;

    void startAsync() throws IOException;

    int localPort();

    ServerConfig config();

    ServerMetrics metrics();

    @Override
    void close();
}

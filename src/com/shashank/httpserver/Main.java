package com.shashank.httpserver;

import com.shashank.httpserver.baselines.SingleThreadedHttpServer;
import com.shashank.httpserver.baselines.ThreadPerRequestHttpServer;
import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.server.HttpServerLifecycle;
import com.shashank.httpserver.server.ThreadPoolHttpServer;
import java.io.IOException;

/**
 * CLI entrypoint launching either the production {@link ThreadPoolHttpServer} or one of the
 * concurrency comparison baselines ({@link ThreadPerRequestHttpServer},
 * {@link SingleThreadedHttpServer}).
 */
public final class Main {

    private Main() {}

    public static HttpServerLifecycle createServer(ServerConfig config) {
        return switch (config.mode()) {
            case THREAD_POOL -> new ThreadPoolHttpServer(config);
            case MULTI_THREADED -> new ThreadPerRequestHttpServer(config);
            case SINGLE_THREADED -> new SingleThreadedHttpServer(config);
        };
    }

    public static void main(String[] args) {
        ServerConfig config;
        try {
            config = ServerConfig.fromArgs(args);
        } catch (ServerConfig.HelpRequestedException ex) {
            printUsage();
            return;
        } catch (IllegalArgumentException ex) {
            System.err.println("Configuration error: " + ex.getMessage());
            printUsage();
            System.exit(2);
            return;
        }

        HttpServerLifecycle server = createServer(config);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (!config.quiet()) {
                System.out.println("\n[Shutdown] Closing HTTP server gracefully...");
            }
            server.close();
        }, "http-shutdown-hook"));

        try {
            server.start();
        } catch (IOException ex) {
            System.err.println("Failed to start server on port " + config.port() + ": " + ex.getMessage());
            System.exit(1);
        }
    }

    private static void printUsage() {
        System.out.println("""
                Custom Multithreaded HTTP Web Server — Shashank Dimri
                Usage: java -cp out com.shashank.httpserver.Main [options]

                Options:
                  --mode=threadpool|multithreaded|singlethreaded   Concurrency engine (default: threadpool)
                  --host=0.0.0.0                                   Bind address (default: 0.0.0.0)
                  --port=8080                                      Listening port (default: 8080)
                  --core-threads=32                                Core thread pool size
                  --max-threads=128                                Maximum thread pool size
                  --queue-capacity=2048                            Bounded request queue depth
                  --backlog=1024                                   TCP ServerSocket accept backlog
                  --static-dir=public                              Static assets directory (default: public)
                  --cache=true|false                               Enable in-memory static file cache
                  --read-timeout-ms=10000                          Socket SO_TIMEOUT in milliseconds
                  --keep-alive-max=100                             Max requests per keep-alive socket
                  --quiet                                          Suppress startup logs
                  --help                                           Show this help message
                """);
    }
}

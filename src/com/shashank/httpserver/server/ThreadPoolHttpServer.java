package com.shashank.httpserver.server;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.metrics.ServerMetrics;
import com.shashank.httpserver.routing.DefaultRoutes;
import com.shashank.httpserver.routing.DynamicHeaderRouter;
import com.shashank.httpserver.staticfiles.StaticFileHandler;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Primary Core Java multithreaded HTTP/1.1 web server backed by a raw TCP/IP {@link ServerSocket}
 * with explicit accept backlog, pre-warmed bounded {@link ThreadPoolExecutor}, dynamic header
 * routing, and cached static asset delivery.
 */
public final class ThreadPoolHttpServer implements HttpServerLifecycle {

    private final ServerConfig config;
    private final ServerMetrics metrics;
    private final StaticFileHandler staticFileHandler;
    private final DynamicHeaderRouter router;
    private final ConnectionHandler connectionHandler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile ServerSocket serverSocket;
    private volatile ThreadPoolExecutor threadPool;
    private volatile Thread acceptorThread;

    public ThreadPoolHttpServer(ServerConfig config) {
        this.config = config;
        this.metrics = new ServerMetrics();
        this.staticFileHandler = new StaticFileHandler(config, metrics);
        this.router = new DynamicHeaderRouter(config, metrics, staticFileHandler);
        DefaultRoutes.register(router);
        this.connectionHandler = new ConnectionHandler(config, router, metrics);
    }

    public DynamicHeaderRouter router() {
        return router;
    }

    @Override
    public ServerConfig config() {
        return config;
    }

    @Override
    public ServerMetrics metrics() {
        return metrics;
    }

    @Override
    public int localPort() {
        ServerSocket ss = this.serverSocket;
        return ss != null ? ss.getLocalPort() : config.port();
    }

    @Override
    public void start() throws IOException {
        initializeResources();
        acceptLoop();
    }

    @Override
    public void startAsync() throws IOException {
        initializeResources();
        Thread acceptor = new Thread(this::acceptLoop, "http-acceptor");
        this.acceptorThread = acceptor;
        acceptor.start();
    }

    private synchronized void initializeResources() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        ThreadFactory factory = new NamedWorkerFactory("http-worker-");
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                config.corePoolSize(),
                config.maxPoolSize(),
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(config.queueCapacity()),
                factory,
                (task, executor) -> {
                    if (task instanceof SocketTask socketTask) {
                        metrics.onConnectionRejected();
                        ConnectionHandler.rejectBusy(socketTask.socket);
                    }
                });
        pool.prestartAllCoreThreads();
        this.threadPool = pool;
        this.metrics.attachThreadPool(pool);

        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        InetAddress bindAddr = "0.0.0.0".equals(config.host())
                ? null
                : InetAddress.getByName(config.host());
        ss.bind(new InetSocketAddress(bindAddr, config.port()), config.acceptBacklog());
        this.serverSocket = ss;

        if (!config.quiet()) {
            System.out.printf(
                    "[ThreadPoolHttpServer] Listening on %s:%d (core=%d, max=%d, queue=%d, backlog=%d, cache=%s)%n",
                    config.host(),
                    ss.getLocalPort(),
                    config.corePoolSize(),
                    config.maxPoolSize(),
                    config.queueCapacity(),
                    config.acceptBacklog(),
                    config.cacheEnabled());
        }
    }

    private void acceptLoop() {
        ServerSocket ss = this.serverSocket;
        ThreadPoolExecutor pool = this.threadPool;
        while (running.get() && ss != null && !ss.isClosed()) {
            try {
                Socket accepted = ss.accept();
                pool.execute(new SocketTask(accepted, connectionHandler));
            } catch (SocketException ex) {
                if (!running.get() || ss.isClosed()) {
                    break;
                }
            } catch (IOException ex) {
                if (running.get() && !config.quiet()) {
                    System.err.println("[ThreadPoolHttpServer] Accept error: " + ex.getMessage());
                }
            }
        }
    }

    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        ServerSocket ss = this.serverSocket;
        if (ss != null && !ss.isClosed()) {
            try {
                ss.close();
            } catch (IOException ignored) {
            }
        }
        Thread acceptor = this.acceptorThread;
        if (acceptor != null && acceptor != Thread.currentThread()) {
            try {
                acceptor.join(2000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        ThreadPoolExecutor pool = this.threadPool;
        if (pool != null) {
            pool.shutdown();
            try {
                if (!pool.awaitTermination(3, TimeUnit.SECONDS)) {
                    pool.shutdownNow();
                }
            } catch (InterruptedException ignored) {
                pool.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    private static final class SocketTask implements Runnable {
        private final Socket socket;
        private final ConnectionHandler handler;

        private SocketTask(Socket socket, ConnectionHandler handler) {
            this.socket = socket;
            this.handler = handler;
        }

        @Override
        public void run() {
            handler.handle(socket, true);
        }
    }

    private static final class NamedWorkerFactory implements ThreadFactory {
        private final String prefix;
        private final AtomicInteger counter = new AtomicInteger(1);

        private NamedWorkerFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, prefix + counter.getAndIncrement());
            t.setDaemon(false);
            return t;
        }
    }
}

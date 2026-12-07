package com.shashank.httpserver.baselines;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.metrics.ServerMetrics;
import com.shashank.httpserver.routing.DefaultRoutes;
import com.shashank.httpserver.routing.DynamicHeaderRouter;
import com.shashank.httpserver.server.ConnectionHandler;
import com.shashank.httpserver.server.HttpServerLifecycle;
import com.shashank.httpserver.staticfiles.StaticFileHandler;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Shared lifecycle base for single-threaded and thread-per-request HTTP baseline servers used to
 * benchmark concurrency and pooling efficiency against {@code ThreadPoolHttpServer}.
 */
abstract class AbstractBaselineHttpServer implements HttpServerLifecycle {

    private final ServerConfig config;
    private final ServerMetrics metrics;
    private final ConnectionHandler connectionHandler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile ServerSocket serverSocket;
    private volatile Thread acceptorThread;

    protected AbstractBaselineHttpServer(ServerConfig config) {
        this.config = config;
        this.metrics = new ServerMetrics();
        StaticFileHandler staticFileHandler = new StaticFileHandler(config, metrics);
        DynamicHeaderRouter router = new DynamicHeaderRouter(config, metrics, staticFileHandler);
        DefaultRoutes.register(router);
        this.connectionHandler = new ConnectionHandler(config, router, metrics);
    }

    protected abstract String serverLabel();

    protected abstract void dispatch(Socket socket, ConnectionHandler handler);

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
        bindSocket();
        acceptLoop();
    }

    @Override
    public void startAsync() throws IOException {
        bindSocket();
        Thread t = new Thread(this::acceptLoop, serverLabel() + "-acceptor");
        this.acceptorThread = t;
        t.start();
    }

    private synchronized void bindSocket() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        InetAddress bindAddr = "0.0.0.0".equals(config.host())
                ? null
                : InetAddress.getByName(config.host());
        ss.bind(new InetSocketAddress(bindAddr, config.port()), config.acceptBacklog());
        this.serverSocket = ss;
        if (!config.quiet()) {
            System.out.printf("[%s] Listening on %s:%d (cache=%s)%n",
                    serverLabel(), config.host(), ss.getLocalPort(), config.cacheEnabled());
        }
    }

    private void acceptLoop() {
        ServerSocket ss = this.serverSocket;
        while (running.get() && ss != null && !ss.isClosed()) {
            try {
                Socket socket = ss.accept();
                dispatch(socket, connectionHandler);
            } catch (SocketException ex) {
                if (!running.get() || ss.isClosed()) {
                    break;
                }
            } catch (IOException ex) {
                if (running.get() && !config.quiet()) {
                    System.err.println("[" + serverLabel() + "] Accept error: " + ex.getMessage());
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
    }
}

package com.shashank.httpserver.baselines;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.server.ConnectionHandler;
import java.net.Socket;

/**
 * Unbounded thread-per-connection HTTP baseline spawning a fresh JVM thread per incoming socket.
 * Demonstrates OS thread allocation overhead relative to a pre-warmed bounded thread pool.
 */
public final class ThreadPerRequestHttpServer extends AbstractBaselineHttpServer {

    public ThreadPerRequestHttpServer(ServerConfig config) {
        super(config);
    }

    @Override
    protected String serverLabel() {
        return "ThreadPerRequestHttpServer";
    }

    @Override
    protected void dispatch(Socket socket, ConnectionHandler handler) {
        Thread worker = new Thread(() -> handler.handle(socket, true), "unbounded-http-worker");
        worker.start();
    }
}

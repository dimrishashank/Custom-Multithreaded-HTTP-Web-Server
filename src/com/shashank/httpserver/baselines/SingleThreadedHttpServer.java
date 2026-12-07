package com.shashank.httpserver.baselines;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.server.ConnectionHandler;
import java.net.Socket;

/**
 * Sequential single-threaded HTTP baseline processing one socket at a time on the acceptor thread.
 * Demonstrates head-of-line blocking under concurrent client workloads.
 */
public final class SingleThreadedHttpServer extends AbstractBaselineHttpServer {

    public SingleThreadedHttpServer(ServerConfig config) {
        super(config);
    }

    @Override
    protected String serverLabel() {
        return "SingleThreadedHttpServer";
    }

    @Override
    protected void dispatch(Socket socket, ConnectionHandler handler) {
        // Disable persistent keep-alive on single-threaded loop to avoid stalling queued clients
        handler.handle(socket, false);
    }
}

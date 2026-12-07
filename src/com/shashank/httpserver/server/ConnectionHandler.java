package com.shashank.httpserver.server;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.http.HttpMethod;
import com.shashank.httpserver.http.HttpParseException;
import com.shashank.httpserver.http.HttpRequest;
import com.shashank.httpserver.http.HttpRequestParser;
import com.shashank.httpserver.http.HttpResponse;
import com.shashank.httpserver.http.HttpResponseWriter;
import com.shashank.httpserver.http.HttpStatus;
import com.shashank.httpserver.metrics.ServerMetrics;
import com.shashank.httpserver.routing.DynamicHeaderRouter;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.function.BooleanSupplier;

/**
 * Handles the full socket lifecycle for a client TCP connection: socket tuning, persistent
 * HTTP/1.1 keep-alive framing, RFC request parsing, dynamic routing, and metrics collection.
 */
public final class ConnectionHandler {

    private static final int IO_BUFFER_BYTES = 8192;

    private final ServerConfig config;
    private final DynamicHeaderRouter router;
    private final ServerMetrics metrics;
    private final BooleanSupplier keepAliveCapacityAvailable;

    public ConnectionHandler(
            ServerConfig config, DynamicHeaderRouter router, ServerMetrics metrics) {
        this(config, router, metrics, () -> true);
    }

    public ConnectionHandler(
            ServerConfig config,
            DynamicHeaderRouter router,
            ServerMetrics metrics,
            BooleanSupplier keepAliveCapacityAvailable) {
        this.config = config;
        this.router = router;
        this.metrics = metrics;
        this.keepAliveCapacityAvailable = keepAliveCapacityAvailable;
    }

    public void handle(Socket socket, boolean allowKeepAlive) {
        metrics.onConnectionOpened();
        try (socket) {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(config.socketReadTimeoutMs());

            BufferedInputStream in = new BufferedInputStream(socket.getInputStream(), IO_BUFFER_BYTES);
            BufferedOutputStream out =
                    new BufferedOutputStream(socket.getOutputStream(), IO_BUFFER_BYTES);

            int timeoutSeconds = Math.max(1, config.socketReadTimeoutMs() / 1000);
            int maxKeepAlive = allowKeepAlive ? config.keepAliveMaxRequests() : 1;

            for (int handled = 0; handled < maxKeepAlive; handled++) {
                long startNanos = System.nanoTime();
                HttpRequest request;
                try {
                    request = HttpRequestParser.parse(in, config);
                } catch (SocketTimeoutException timeoutEx) {
                    if (handled == 0) {
                        writeErrorSafely(
                                out,
                                HttpResponse.errorJson(
                                        HttpStatus.REQUEST_TIMEOUT, "Client request timed out"),
                                System.nanoTime() - startNanos);
                    }
                    break;
                } catch (HttpParseException parseEx) {
                    HttpResponse err = HttpResponse.errorJson(parseEx.status(), parseEx.getMessage())
                            .headers(parseEx.headers());
                    writeErrorSafely(out, err, System.nanoTime() - startNanos);
                    break;
                }

                if (request == null) {
                    break;
                }

                HttpResponse response;
                try {
                    response = router.route(request);
                } catch (Exception ex) {
                    response = HttpResponse.errorJson(
                            HttpStatus.INTERNAL_SERVER_ERROR, "Unhandled server error");
                }

                boolean keepOpen = allowKeepAlive
                        && request.keepAlive()
                        && (handled + 1 < maxKeepAlive)
                        && keepAliveCapacityAvailable.getAsBoolean();

                long elapsed = System.nanoTime() - startNanos;
                metrics.onRequestCompleted(request.method(), response.status(), elapsed);

                HttpResponseWriter.write(
                        out, response, request.method(), keepOpen, timeoutSeconds, maxKeepAlive);

                if (!keepOpen) {
                    break;
                }
            }
        } catch (SocketException ignored) {
            // Peer closed or reset the TCP socket
        } catch (IOException ex) {
            if (!config.quiet()) {
                System.err.println("[ConnectionHandler] I/O error: " + ex.getMessage());
            }
        } finally {
            metrics.onConnectionClosed();
        }
    }

    public static void rejectBusy(Socket socket) {
        try (socket) {
            socket.setTcpNoDelay(true);
            HttpResponse busy = HttpResponse.errorJson(
                            HttpStatus.SERVICE_UNAVAILABLE, "Server thread pool saturated; retry shortly")
                    .header("Retry-After", "1");
            HttpResponseWriter.write(socket.getOutputStream(), busy, HttpMethod.GET, false, 1, 1);
        } catch (IOException ignored) {
            // Best-effort rejection response
        }
    }

    private void writeErrorSafely(BufferedOutputStream out, HttpResponse error, long elapsedNanos) {
        metrics.onRequestCompleted(null, error.status(), elapsedNanos);
        try {
            HttpResponseWriter.write(out, error, HttpMethod.GET, false, 1, 1);
        } catch (IOException ignored) {
            // Client already disconnected
        }
    }
}

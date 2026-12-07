package com.shashank.httpserver.routing;

import com.shashank.httpserver.config.ServerConfig;
import com.shashank.httpserver.http.HttpRequest;
import com.shashank.httpserver.metrics.ServerMetrics;
import com.shashank.httpserver.staticfiles.StaticFileHandler;
import java.util.Map;

/**
 * Execution context passed to route handlers containing parsed request data, extracted path
 * parameters, server configuration, and metrics access.
 */
public record RouteContext(
        HttpRequest request,
        Map<String, String> pathParams,
        ServerConfig config,
        ServerMetrics metrics,
        StaticFileHandler staticFileHandler) {

    public String pathParam(String name) {
        return pathParams.get(name);
    }
}

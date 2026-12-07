package com.shashank.httpserver.routing;

import com.shashank.httpserver.http.HttpResponse;

/**
 * Functional handler interface executed once a route and its header rules match an incoming request.
 */
@FunctionalInterface
public interface RouteHandler {
    HttpResponse handle(RouteContext context);
}

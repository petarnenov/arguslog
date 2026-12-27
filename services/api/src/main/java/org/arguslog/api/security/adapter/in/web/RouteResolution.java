package org.arguslog.api.security.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.web.router.RouteAttributes;
import io.micronaut.web.router.Router;

/** What routing decided about a request, which the request filters depend on. */
public enum RouteResolution {
  HANDLED,
  NO_SUCH_PATH,
  /** The path exists, but not for this method, content type or accepted type. */
  REFUSED;

  public static RouteResolution of(Router router, HttpRequest<?> request) {
    // Micronaut also routes a path with a trailing slash, which this API never served.
    if (request.getPath().length() > 1 && request.getPath().endsWith("/")) {
      return NO_SUCH_PATH;
    }
    if (RouteAttributes.getRouteMatch(request).isPresent()) {
      return HANDLED;
    }
    return router.findAny(request).isEmpty() ? NO_SUCH_PATH : REFUSED;
  }
}

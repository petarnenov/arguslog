package org.arguslog.api.adapter.in.web.access;

import io.micronaut.http.HttpRequest;
import io.micronaut.web.router.RouteAttributes;
import org.arguslog.api.security.AccessException;

/** Reads the identifier a guard needs from the matched route. */
final class PathVariables {

  private PathVariables() {}

  static long identifier(HttpRequest<?> request, String name) {
    Object value =
        RouteAttributes.getRouteMatch(request)
            .map(match -> match.getVariableValues().get(name))
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "Access guard on a route without a {" + name + "} path variable"));
    try {
      return Long.parseLong(value.toString());
    } catch (NumberFormatException e) {
      throw AccessException.notFound(0); // surface as 404; bogus path
    }
  }
}

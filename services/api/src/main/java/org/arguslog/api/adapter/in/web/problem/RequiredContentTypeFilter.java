package org.arguslog.api.adapter.in.web.problem;

import io.micronaut.core.order.Ordered;
import io.micronaut.core.type.Argument;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.http.exceptions.HttpStatusException;
import io.micronaut.web.router.RouteAttributes;
import io.micronaut.web.router.RouteMatch;
import io.micronaut.web.router.Router;
import org.arguslog.api.security.adapter.in.web.RequestFilterOrder;
import org.arguslog.api.security.adapter.in.web.RouteResolution;

/**
 * A route that declares what it consumes refuses a request that names no content type, which the
 * router would accept, unless the request has no body and the route's body is optional. The refusal
 * precedes the user sync, the rate limit and the access checks, as a routing refusal does.
 */
@ServerFilter("/api/**")
class RequiredContentTypeFilter implements Ordered {

  private final Router router;

  RequiredContentTypeFilter(Router router) {
    this.router = router;
  }

  @RequestFilter
  void refuse(HttpRequest<?> request) {
    if (request.getContentType().isEmpty() && reachesRouteThatNeedsContentType(request)) {
      throw new HttpStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported Media Type");
    }
  }

  private boolean reachesRouteThatNeedsContentType(HttpRequest<?> request) {
    return RouteResolution.of(router, request) == RouteResolution.HANDLED
        && RouteAttributes.getRouteMatch(request)
            .filter(this::declaresConsumes)
            .filter(route -> carriesBody(request) || !acceptsNoBody(route))
            .isPresent();
  }

  private boolean declaresConsumes(RouteMatch<?> route) {
    return route.getAnnotationMetadata().hasAnnotation(Consumes.class);
  }

  private boolean carriesBody(HttpRequest<?> request) {
    return request.getContentLength() > 0
        || request.getHeaders().contains(HttpHeaders.TRANSFER_ENCODING);
  }

  private boolean acceptsNoBody(RouteMatch<?> route) {
    return route.getRouteInfo().getRequestBodyType().filter(Argument::isNullable).isPresent();
  }

  @Override
  public int getOrder() {
    return RequestFilterOrder.REQUIRED_CONTENT_TYPE;
  }
}

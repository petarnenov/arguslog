package org.arguslog.api.adapter.in.web.problem;

import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.http.exceptions.HttpStatusException;
import org.arguslog.api.security.adapter.in.web.RequestFilterOrder;

/** A path with a trailing slash is not an address of this API, although the router accepts it. */
@ServerFilter("/api/**")
class TrailingSlashFilter implements Ordered {

  @RequestFilter
  void refuse(HttpRequest<?> request) {
    if (request.getPath().endsWith("/")) {
      throw new HttpStatusException(HttpStatus.NOT_FOUND, "Not Found");
    }
  }

  @Override
  public int getOrder() {
    return RequestFilterOrder.TRAILING_SLASH;
  }
}

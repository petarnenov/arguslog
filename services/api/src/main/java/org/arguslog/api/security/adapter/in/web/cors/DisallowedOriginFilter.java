package org.arguslog.api.security.adapter.in.web.cors;

import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.http.server.annotation.PreMatching;
import org.jspecify.annotations.Nullable;

/**
 * Refuses every cross-origin request from an origin that is not configured. The server's CORS
 * filter, which decorates the answers to configured origins, lets unknown ones through unless the
 * server is addressed as localhost.
 */
@ServerFilter(ServerFilter.MATCH_ALL_PATTERN)
class DisallowedOriginFilter implements Ordered {

  private static final String REJECTION = "Invalid CORS request";

  private final ConfiguredOrigins origins;

  DisallowedOriginFilter(ConfiguredOrigins origins) {
    this.origins = origins;
  }

  @PreMatching
  @RequestFilter
  @Nullable HttpResponse<?> refuse(HttpRequest<?> request) {
    boolean refused =
        request
            .getHeaders()
            .findFirst(HttpHeaders.ORIGIN)
            .filter(origin -> !isOwnOrigin(request, origin) && !origins.contains(origin))
            .isPresent();
    return refused
        ? HttpResponse.status(HttpStatus.FORBIDDEN)
            .contentType(MediaType.TEXT_PLAIN_TYPE)
            .body(REJECTION)
        : null;
  }

  @Override
  public int getOrder() {
    return CorsFilterOrder.REFUSAL;
  }

  private static boolean isOwnOrigin(HttpRequest<?> request, String origin) {
    String scheme = request.isSecure() ? "https" : "http";
    return origin.equalsIgnoreCase(scheme + "://" + request.getHeaders().get(HttpHeaders.HOST));
  }
}

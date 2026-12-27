package org.arguslog.api.security.adapter.in.web.cors;

import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.http.server.annotation.PreMatching;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Answers the preflight of a configured origin for any path and method, echoing what was asked for.
 * The server's CORS filter would refuse a method that has no route on the path.
 */
@ServerFilter(ServerFilter.MATCH_ALL_PATTERN)
class PreflightFilter implements Ordered {

  private final ConfiguredOrigins origins;

  PreflightFilter(ConfiguredOrigins origins) {
    this.origins = origins;
  }

  @PreMatching
  @RequestFilter
  @Nullable HttpResponse<?> answer(HttpRequest<?> request) {
    String origin = request.getHeaders().get(HttpHeaders.ORIGIN);
    String method = request.getHeaders().get(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD);
    if (request.getMethod() != HttpMethod.OPTIONS
        || origin == null
        || method == null
        || !origins.contains(origin)) {
      return null;
    }
    MutableHttpResponse<?> response =
        HttpResponse.ok()
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin)
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, method)
            .header(HttpHeaders.VARY, HttpHeaders.ORIGIN)
            .header(HttpHeaders.VARY, HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD)
            .header(HttpHeaders.VARY, HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS);
    String requestedHeaders = requestedHeaders(request);
    if (!requestedHeaders.isEmpty()) {
      response.header(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, requestedHeaders);
    }
    return response;
  }

  @Override
  public int getOrder() {
    return CorsFilterOrder.PREFLIGHT;
  }

  private static String requestedHeaders(HttpRequest<?> request) {
    return request.getHeaders().getAll(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS).stream()
        .flatMap(value -> Arrays.stream(value.split(",")))
        .map(String::strip)
        .filter(name -> !name.isEmpty())
        .collect(Collectors.joining(", "));
  }
}

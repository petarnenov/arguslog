package org.arguslog.ingest.adapter.in.web.cors;

import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ResponseFilter;
import io.micronaut.http.annotation.ServerFilter;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Applies a {@link CorsPolicy} per path, which the server-wide CORS settings cannot express. */
@ServerFilter(ServerFilter.MATCH_ALL_PATTERN)
public class CorsPolicyFilter implements Ordered {

  private static final String REJECTION = "Invalid CORS request";

  @RequestFilter
  public @Nullable HttpResponse<?> answerPreflightOrReject(HttpRequest<?> request) {
    Optional<CorsPolicy> policy = CorsPolicy.forPath(request.getPath());
    Optional<String> origin = request.getHeaders().findFirst(HttpHeaders.ORIGIN);
    if (policy.isEmpty() || origin.isEmpty()) {
      return null;
    }
    if (isPreflight(request)) {
      return preflight(policy.get(), origin.get(), request);
    }
    return policy.get().allows(request.getMethod()) ? null : rejection();
  }

  @ResponseFilter
  public void addCorsHeaders(HttpRequest<?> request, MutableHttpResponse<?> response) {
    Optional<CorsPolicy> policy = CorsPolicy.forPath(request.getPath());
    if (policy.isEmpty()) {
      return;
    }
    response.getHeaders().add(HttpHeaders.VARY, HttpHeaders.ORIGIN);
    response.getHeaders().add(HttpHeaders.VARY, HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD);
    response.getHeaders().add(HttpHeaders.VARY, HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS);
    request
        .getHeaders()
        .findFirst(HttpHeaders.ORIGIN)
        .filter(__ -> !isPreflight(request) && policy.get().allows(request.getMethod()))
        .ifPresent(
            origin ->
                response
                    .getHeaders()
                    .set(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                        policy.get().allowedOrigin(origin)));
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }

  private static boolean isPreflight(HttpRequest<?> request) {
    return request.getMethod() == HttpMethod.OPTIONS
        && request.getHeaders().contains(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD);
  }

  private static HttpResponse<?> preflight(
      CorsPolicy policy, String origin, HttpRequest<?> request) {
    HttpMethod method =
        HttpMethod.parse(request.getHeaders().get(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD));
    List<String> requested = requestedHeaders(request);
    List<String> allowed = policy.allowedAmong(requested);
    if (!policy.allows(method) || (!requested.isEmpty() && allowed.isEmpty())) {
      return rejection();
    }
    MutableHttpResponse<?> response =
        HttpResponse.ok()
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, policy.allowedOrigin(origin))
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, joined(policy.methods()))
            .header(
                HttpHeaders.ACCESS_CONTROL_MAX_AGE, String.valueOf(policy.maxAge().toSeconds()));
    if (!allowed.isEmpty()) {
      response.header(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, String.join(", ", allowed));
    }
    return response;
  }

  private static List<String> requestedHeaders(HttpRequest<?> request) {
    return request.getHeaders().getAll(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS).stream()
        .flatMap(value -> Arrays.stream(value.split(",")))
        .map(String::trim)
        .filter(name -> !name.isEmpty())
        .toList();
  }

  private static String joined(List<HttpMethod> methods) {
    return String.join(",", methods.stream().map(HttpMethod::name).toList());
  }

  private static HttpResponse<?> rejection() {
    return HttpResponse.status(HttpStatus.FORBIDDEN)
        .contentType(MediaType.TEXT_PLAIN_TYPE)
        .body(REJECTION);
  }
}

package org.arguslog.api.adapter.in.web.problem;

import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.server.exceptions.response.ErrorContext;
import io.micronaut.http.server.exceptions.response.ErrorResponseProcessor;
import jakarta.inject.Singleton;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The answer to every error the API does not answer itself: routing, body parsing, validation and
 * unhandled failures. It is part of the published contract and never carries exception text. An
 * anonymous caller learns nothing beyond "unauthorized".
 */
@Singleton
class DefaultErrorBodyProcessor implements ErrorResponseProcessor<Map<String, Object>> {

  private static final DateTimeFormatter TIMESTAMP =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSxxx").withZone(ZoneOffset.UTC);

  private final Clock clock;

  DefaultErrorBodyProcessor(Clock clock) {
    this.clock = clock;
  }

  @Override
  public MutableHttpResponse<Map<String, Object>> processResponse(
      ErrorContext errorContext, MutableHttpResponse<?> response) {
    HttpRequest<?> request = errorContext.getRequest();
    if (request.getUserPrincipal().isEmpty()) {
      return unauthorized(response);
    }
    HttpStatus status = response.status();
    if (status == HttpStatus.NOT_ACCEPTABLE || request.getMethod() == HttpMethod.HEAD) {
      return response.<Map<String, Object>>body(null);
    }
    if (status == HttpStatus.METHOD_NOT_ALLOWED) {
      hideImplicitHead(response);
    }
    if (status == HttpStatus.UNSUPPORTED_MEDIA_TYPE) {
      response.header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON);
    }
    return response.body(body(request, status)).contentType(MediaType.APPLICATION_JSON_TYPE);
  }

  private static MutableHttpResponse<Map<String, Object>> unauthorized(
      MutableHttpResponse<?> response) {
    response.getHeaders().remove(HttpHeaders.ALLOW);
    return response
        .status(HttpStatus.UNAUTHORIZED)
        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        .body((Map<String, Object>) null);
  }

  /** Clients are told the declared methods, not the HEAD the server derives from each GET. */
  private static void hideImplicitHead(MutableHttpResponse<?> response) {
    String allowed = response.getHeaders().get(HttpHeaders.ALLOW);
    if (allowed != null) {
      response
          .getHeaders()
          .set(
              HttpHeaders.ALLOW,
              Arrays.stream(allowed.split(","))
                  .map(String::strip)
                  .filter(method -> !method.equals(HttpMethod.HEAD.name()))
                  .collect(Collectors.joining(",")));
    }
  }

  private Map<String, Object> body(HttpRequest<?> request, HttpStatus status) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("timestamp", TIMESTAMP.format(clock.instant()));
    body.put("status", status.getCode());
    body.put("error", status.getReason());
    body.put("path", request.getPath());
    return body;
  }
}

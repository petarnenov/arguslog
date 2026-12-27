package org.arguslog.ingest.adapter.in.web.error;

import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.server.exceptions.response.ErrorContext;
import io.micronaut.http.server.exceptions.response.ErrorResponseProcessor;
import jakarta.inject.Singleton;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The body of every error the service does not answer itself. It is part of the published contract
 * of the event endpoint, and it never carries exception text.
 */
@Singleton
public class DefaultErrorBodyProcessor implements ErrorResponseProcessor<Map<String, Object>> {

  private static final DateTimeFormatter TIMESTAMP =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSxxx").withZone(ZoneOffset.UTC);

  private final Clock clock;

  public DefaultErrorBodyProcessor(Clock clock) {
    this.clock = clock;
  }

  @Override
  public MutableHttpResponse<Map<String, Object>> processResponse(
      ErrorContext errorContext, MutableHttpResponse<?> response) {
    if (errorContext.getRequest().getMethod() == HttpMethod.HEAD) {
      return response.body(Map.of());
    }
    Map<String, Object> body = body(errorContext.getRequest().getPath(), response.status());
    return response.body(body).contentType(MediaType.APPLICATION_JSON_TYPE);
  }

  private Map<String, Object> body(String path, HttpStatus status) {
    // The server's own size limit answers like the endpoint's payload rule does.
    if (status == HttpStatus.REQUEST_ENTITY_TOO_LARGE) {
      return Map.of("error", "payload_too_large");
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("timestamp", TIMESTAMP.format(clock.instant()));
    body.put("status", status.getCode());
    body.put("error", status.getReason());
    body.put("path", path);
    return body;
  }
}

package org.arguslog.ingest.adapter.in.web;

import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.annotation.Post;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.arguslog.ingest.application.IngestEventUseCase;
import org.arguslog.ingest.application.IngestEventUseCase.Command;
import org.arguslog.ingest.application.IngestEventUseCase.Result;
import org.jspecify.annotations.Nullable;

@Controller("/api/{projectId}/events")
@Tag(name = "event-ingest-controller")
public class EventIngestController {

  private static final String AUTH_HEADER = "X-Arguslog-Auth";
  private static final String AUTH_PREFIX = "Arguslog DSN ";

  private final IngestEventUseCase ingest;

  public EventIngestController(IngestEventUseCase ingest) {
    this.ingest = ingest;
  }

  @Post(consumes = MediaType.APPLICATION_JSON, produces = MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @ApiResponse(responseCode = "200", description = "OK")
  public HttpResponse<Map<String, Object>> ingest(
      long projectId,
      @Header(AUTH_HEADER) @Nullable String authHeader,
      @Body String rawPayload,
      HttpRequest<?> request) {

    String dsn = parseDsn(authHeader);
    if (dsn == null) {
      return error(HttpStatus.UNAUTHORIZED, "missing_or_malformed_dsn");
    }

    Result result =
        ingest.ingest(
            new Command(projectId, dsn, rawPayload, clientIp(request), userAgent(request)));

    return switch (result) {
      case Result.Accepted accepted ->
          HttpResponse.<Map<String, Object>>accepted()
              .body(Map.of("eventId", accepted.envelope().eventId().toString()));
      case Result.Unauthorized __ -> error(HttpStatus.UNAUTHORIZED, "invalid_dsn");
      case Result.RateLimited __ ->
          error(HttpStatus.TOO_MANY_REQUESTS, "rate_limited").header(HttpHeaders.RETRY_AFTER, "1");
      case Result.QuotaExceeded __ -> error(HttpStatus.TOO_MANY_REQUESTS, "quota_exceeded");
      case Result.PayloadTooLarge __ ->
          error(HttpStatus.REQUEST_ENTITY_TOO_LARGE, "payload_too_large");
    };
  }

  private static MutableHttpResponse<Map<String, Object>> error(HttpStatus status, String code) {
    return HttpResponse.<Map<String, Object>>status(status).body(Map.of("error", code));
  }

  private static @Nullable String parseDsn(@Nullable String header) {
    if (header == null || !header.startsWith(AUTH_PREFIX)) {
      return null;
    }
    String value = header.substring(AUTH_PREFIX.length()).trim();
    return value.isEmpty() ? null : value;
  }

  private static String clientIp(HttpRequest<?> request) {
    String forwarded = request.getHeaders().get("X-Forwarded-For");
    if (forwarded != null && !forwarded.isBlank()) {
      int comma = forwarded.indexOf(',');
      return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
    }
    return request.getRemoteAddress().getAddress().getHostAddress();
  }

  private static @Nullable String userAgent(HttpRequest<?> request) {
    return request.getHeaders().get(HttpHeaders.USER_AGENT);
  }
}

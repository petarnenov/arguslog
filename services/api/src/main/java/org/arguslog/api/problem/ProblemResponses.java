package org.arguslog.api.problem;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Builds the problem+json answers of this API. The caller supplies the fixed texts. */
public final class ProblemResponses {

  private static final String TYPE_BASE = "https://arguslog.org/problems/";
  private static final MediaType PROBLEM_JSON = new MediaType("application/problem+json");

  private ProblemResponses() {}

  /**
   * @param typeSlug the last segment of the problem type address
   * @param detail omitted from the body when null
   */
  public static MutableHttpResponse<Map<String, Object>> problem(
      HttpRequest<?> request,
      HttpStatus status,
      String typeSlug,
      String title,
      @Nullable String detail) {
    return problem(request, status, typeSlug, title, detail, Map.of());
  }

  /**
   * @param properties additional members, written after the standard ones in iteration order
   */
  public static MutableHttpResponse<Map<String, Object>> problem(
      HttpRequest<?> request,
      HttpStatus status,
      String typeSlug,
      String title,
      @Nullable String detail,
      Map<String, ?> properties) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", TYPE_BASE + typeSlug);
    body.put("title", title);
    body.put("status", status.getCode());
    if (detail != null) {
      body.put("detail", detail);
    }
    body.put("instance", request.getUri().getRawPath());
    body.putAll(properties);
    return HttpResponse.<Map<String, Object>>status(status).body(body).contentType(PROBLEM_JSON);
  }
}

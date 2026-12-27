package org.arguslog.ingest.adapter.in.web.cors;

import io.micronaut.http.HttpMethod;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Who may call a group of paths from a browser. No policy allows credentials: nothing here is
 * authenticated by cookies.
 *
 * @param echoesOrigin whether the response names the caller's origin instead of {@code *}
 */
record CorsPolicy(
    Pattern paths,
    List<HttpMethod> methods,
    List<String> headers,
    boolean echoesOrigin,
    Duration maxAge) {

  /**
   * Browser SDKs run on customers' own apps, so any origin may post an event. The DSN public key is
   * what authenticates a request, not the origin.
   */
  private static final CorsPolicy EVENT_INGEST =
      new CorsPolicy(
          Pattern.compile("/api/[^/]+/events"),
          List.of(HttpMethod.POST, HttpMethod.OPTIONS),
          List.of("Content-Type", "X-Arguslog-Auth"),
          true,
          Duration.ofHours(1));

  /** The public status page on arguslog.org reads the health endpoints from the browser. */
  private static final CorsPolicy MANAGEMENT =
      new CorsPolicy(
          Pattern.compile("/actuator/(health|info|metrics)(/.*)?"),
          List.of(HttpMethod.GET, HttpMethod.OPTIONS),
          List.of(),
          false,
          Duration.ofMinutes(30));

  static Optional<CorsPolicy> forPath(String path) {
    return List.of(EVENT_INGEST, MANAGEMENT).stream()
        .filter(policy -> policy.paths().matcher(path).matches())
        .findFirst();
  }

  String allowedOrigin(String origin) {
    return echoesOrigin ? origin : "*";
  }

  boolean allows(HttpMethod method) {
    return methods.contains(method);
  }

  /** The requested headers that may be sent, spelled as the caller spelled them. */
  List<String> allowedAmong(List<String> requested) {
    return requested.stream()
        .filter(name -> headers.stream().anyMatch(name::equalsIgnoreCase))
        .toList();
  }
}

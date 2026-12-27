package org.arguslog.api.security.ratelimit;

import io.github.bucket4j.ConsumptionProbe;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ResponseFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.web.router.Router;
import java.time.Duration;
import org.arguslog.api.security.adapter.in.web.RequestFilterOrder;
import org.arguslog.api.security.adapter.in.web.RouteResolution;
import org.arguslog.api.security.ratelimit.ApiRateLimiter.Tier;
import org.jspecify.annotations.Nullable;

/**
 * Spends one token of {@link ApiRateLimiter} per request. The bucket key is the user for an
 * authenticated request and the client address otherwise; {@code X-Forwarded-For} is trusted
 * because Cloudflare is the first hop on app/api/auth subdomains. Public webhooks use the strict
 * tier.
 */
@ServerFilter("/api/**")
@Requires(property = "arguslog.ratelimit.enabled", value = "true", defaultValue = "true")
class RateLimitFilter implements Ordered {

  private static final String STRICT_PATHS = "/api/v1/webhooks/";
  private static final String REMAINING_HEADER = "X-RateLimit-Remaining";
  private static final String REMAINING_ATTRIBUTE = RateLimitFilter.class.getName() + ".remaining";
  private static final String PROBLEM_TYPE = "application/problem+json;charset=ISO-8859-1";

  private final ApiRateLimiter limiter;
  private final Router router;

  RateLimitFilter(ApiRateLimiter limiter, Router router) {
    this.limiter = limiter;
    this.router = router;
  }

  @RequestFilter
  @Nullable HttpResponse<?> limit(HttpRequest<?> request) {
    if (RouteResolution.of(router, request) == RouteResolution.REFUSED) {
      return null;
    }
    Tier tier = request.getPath().startsWith(STRICT_PATHS) ? Tier.STRICT : Tier.DEFAULT;
    ConsumptionProbe probe = limiter.tryConsume(tier, key(request));
    request.setAttribute(REMAINING_ATTRIBUTE, probe.getRemainingTokens());
    return probe.isConsumed() ? null : tooManyRequests(probe);
  }

  @ResponseFilter
  void reportRemaining(HttpRequest<?> request, MutableHttpResponse<?> response) {
    request
        .getAttribute(REMAINING_ATTRIBUTE, Long.class)
        .ifPresent(remaining -> response.getHeaders().set(REMAINING_HEADER, remaining.toString()));
  }

  @Override
  public int getOrder() {
    return RequestFilterOrder.RATE_LIMIT;
  }

  private static HttpResponse<?> tooManyRequests(ConsumptionProbe probe) {
    long retryAfterSeconds =
        Math.max(1, Duration.ofNanos(probe.getNanosToWaitForRefill()).getSeconds());
    return HttpResponse.status(HttpStatus.TOO_MANY_REQUESTS)
        .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds))
        .header(REMAINING_HEADER, String.valueOf(probe.getRemainingTokens()))
        .contentType(PROBLEM_TYPE)
        .body(
            "{\"title\":\"Rate limit exceeded\",\"status\":429,\"retryAfterSeconds\":"
                + retryAfterSeconds
                + "}");
  }

  private static String key(HttpRequest<?> request) {
    return request
        .getUserPrincipal()
        .map(user -> "u:" + user.getName())
        .orElseGet(() -> "ip:" + clientIp(request));
  }

  private static String clientIp(HttpRequest<?> request) {
    String forwarded = request.getHeaders().get("X-Forwarded-For");
    if (forwarded != null && !forwarded.isBlank()) {
      int comma = forwarded.indexOf(',');
      return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
    }
    return request.getRemoteAddress().getAddress().getHostAddress();
  }
}

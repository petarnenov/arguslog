package org.arguslog.api.slack.adapter.in.web;

import io.micronaut.context.annotation.Requires;
import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.web.router.Router;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.arguslog.api.security.adapter.in.web.RequestFilterOrder;
import org.arguslog.api.security.adapter.in.web.RouteResolution;
import org.arguslog.api.slack.application.SlackSigningVerifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The only authentication of Slack's requests, which carry no bearer token. Slack signs the exact
 * bytes it sends, so the signature is checked on the raw body, before anything binds the form.
 */
@ServerFilter(
    value = {SlackSignatureFilter.COMMANDS_PATH, SlackSignatureFilter.INTERACTIVITY_PATH},
    methods = HttpMethod.POST)
@Requires(property = "arguslog.slack.enabled", value = "true", defaultValue = "true")
class SlackSignatureFilter implements Ordered {

  static final String COMMANDS_PATH = "/api/v1/slack/commands";
  static final String INTERACTIVITY_PATH = "/api/v1/slack/interactivity";

  private static final String VERIFIED_BODY = SlackSignatureFilter.class.getName() + ".body";
  private static final Logger log = LoggerFactory.getLogger(SlackSignatureFilter.class);

  private final SlackSigningVerifier verifier;
  private final Router router;

  SlackSignatureFilter(SlackSigningVerifier verifier, Router router) {
    this.verifier = verifier;
    this.router = router;
  }

  /** The signed body, present only when this filter has verified the request. */
  static Optional<String> verifiedBody(HttpRequest<?> request) {
    return request
        .getAttribute(VERIFIED_BODY, byte[].class)
        .map(body -> new String(body, StandardCharsets.UTF_8));
  }

  @Override
  public int getOrder() {
    return RequestFilterOrder.TRAILING_SLASH + 100;
  }

  @RequestFilter
  @Nullable HttpResponse<?> verify(HttpRequest<?> request, @Body byte @Nullable [] body) {
    // A request that routing refuses keeps its 404, 405 or 415.
    if (RouteResolution.of(router, request) != RouteResolution.HANDLED) {
      return null;
    }
    byte[] signed = body == null ? new byte[0] : body;
    String timestamp = request.getHeaders().get("X-Slack-Request-Timestamp");
    String signature = request.getHeaders().get("X-Slack-Signature");
    if (!verifier.verify(timestamp, signed, signature)) {
      logRejection(request, timestamp, signature);
      return HttpResponse.unauthorized();
    }
    request.setAttribute(VERIFIED_BODY, signed);
    return null;
  }

  private static void logRejection(
      HttpRequest<?> request, @Nullable String timestamp, @Nullable String signature) {
    if (INTERACTIVITY_PATH.equals(request.getPath())) {
      log.warn("rejecting Slack interactivity payload with bad signature");
      return;
    }
    log.warn(
        "rejecting Slack command with bad signature (timestamp={}, signature_prefix={})",
        timestamp,
        signature == null ? "null" : signature.substring(0, Math.min(8, signature.length())));
  }
}

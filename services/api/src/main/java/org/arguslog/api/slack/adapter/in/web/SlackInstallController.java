package org.arguslog.api.slack.adapter.in.web;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.application.port.OrgWriteRepository;
import org.arguslog.api.domain.Org;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.slack.application.SlackInstallStateCodec;
import org.arguslog.api.slack.application.SlackOAuthProperties;
import org.arguslog.api.slack.application.SlackOAuthService;
import org.arguslog.api.slack.application.port.SlackWorkspaceWriteRepository;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/*
 * Slack OAuth install flow. Two endpoints:
 *
 * <ol>
 *   <li>{@code GET /api/v1/orgs/{orgId}/integrations/slack/oauth/install} — JWT-protected. Returns
 *       {@code 200 {authorizeUrl}} as JSON so the dashboard can navigate the browser to Slack
 *       itself. We can't 302 directly because the dashboard and api live on different origins
 *       (app.arguslog.org vs api.arguslog.org) — a top-level browser navigation to this endpoint
 *       carries no {@code Authorization: Bearer} header and hits 401 before the controller can
 *       build the redirect.
 *   <li>{@code GET /api/v1/slack/oauth/callback} — anonymous, like everything under {@code
 *       /api/v1/slack/*}. The signed state IS the authentication; it carries the orgId + userId from
 *       the install step, so Slack callbacks for a different org can't sneak through.
 * </ol>
 *
 * <p>Both endpoints short-circuit to 503 when {@link SlackOAuthProperties#configured()} is false
 * (self-hoster hasn't created a Slack app yet) instead of forwarding a half-broken request to Slack
 * and confusing the user with a generic 4xx from Slack.
 */
@Requires(property = "arguslog.slack.enabled", value = "true", defaultValue = "true")
@Controller
@Tag(name = "slack-install-controller")
class SlackInstallController {

  private static final Logger log = LoggerFactory.getLogger(SlackInstallController.class);
  private static final String TEXT_UTF_8 = "text/plain;charset=UTF-8";

  private final SlackOAuthProperties props;
  private final SlackInstallStateCodec stateCodec;
  private final SlackOAuthService oauth;
  private final SlackWorkspaceWriteRepository workspaces;
  private final OrgWriteRepository orgs;
  private final CurrentActor actor;

  SlackInstallController(
      SlackOAuthProperties props,
      SlackInstallStateCodec stateCodec,
      SlackOAuthService oauth,
      SlackWorkspaceWriteRepository workspaces,
      OrgWriteRepository orgs,
      CurrentActor actor) {
    this.props = props;
    this.stateCodec = stateCodec;
    this.oauth = oauth;
    this.workspaces = workspaces;
    this.orgs = orgs;
    this.actor = actor;
  }

  @Schema(name = "InstallResponse")
  record InstallResponse(String authorizeUrl) {}

  @Get("/api/v1/orgs/{orgId}/integrations/slack/oauth/install")
  @Produces(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "install")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<?> install(long orgId) {
    if (!props.configured()) return notConfigured();
    UUID userId = actor.userId();
    String state = stateCodec.encode(orgId, userId);
    String authorizeUrl = oauth.buildAuthorizeUrl(state, props.redirectUri());
    return HttpResponse.ok(new InstallResponse(authorizeUrl));
  }

  @Get("/api/v1/slack/oauth/callback")
  @Produces(MediaType.TEXT_PLAIN)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "callback")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<String> callback(
      @Parameter(required = false) @QueryValue("code") @Nullable String code,
      @Parameter(required = false) @QueryValue("state") @Nullable String state,
      @Parameter(required = false) @QueryValue("error") @Nullable String slackError) {
    if (!props.configured()) return notConfigured().contentType(TEXT_UTF_8);

    // Slack reports user-cancelled / error scenarios via ?error=... — surface that as a
    // friendly redirect with a query flag, not an opaque 4xx. Slack still echoes state on
    // error, so we can usually decode it to land on the right org's integrations page.
    if (slackError != null && !slackError.isBlank()) {
      log.info("slack oauth callback returned error={}", slackError);
      Long orgIdForRedirect = null;
      if (state != null
          && !state.isBlank()
          && stateCodec.decode(state) instanceof SlackInstallStateCodec.Result.Ok ok) {
        orgIdForRedirect = ok.orgId();
      }
      return redirectToDashboard(orgIdForRedirect, "error=" + slackError);
    }
    if (code == null || code.isBlank() || state == null || state.isBlank()) {
      return text(HttpStatus.BAD_REQUEST, "missing code or state");
    }

    SlackInstallStateCodec.Result decoded = stateCodec.decode(state);
    if (!(decoded instanceof SlackInstallStateCodec.Result.Ok ok)) {
      var reason = ((SlackInstallStateCodec.Result.Invalid) decoded).reason();
      log.warn("slack oauth callback rejected: state {}", reason);
      return text(HttpStatus.UNAUTHORIZED, "bad state");
    }

    SlackOAuthService.Result exchanged = oauth.exchangeCode(code, props.redirectUri());
    if (!(exchanged instanceof SlackOAuthService.Result.Success success)) {
      var err = ((SlackOAuthService.Result.Failure) exchanged).error();
      log.warn("slack token exchange failed for org={}: {}", ok.orgId(), err);
      return redirectToDashboard(ok.orgId(), "error=token_exchange_" + err);
    }

    workspaces.upsert(
        success.teamId(),
        success.teamName().isBlank() ? success.teamId() : success.teamName(),
        success.botAccessToken(),
        ok.orgId(),
        null, // default project picked from the dashboard after install
        ok.userId(),
        success.incomingWebhookUrl(),
        success.incomingWebhookChannel());
    log.info(
        "slack workspace installed: team={} ({}), org={}, by user={}",
        success.teamName(),
        success.teamId(),
        ok.orgId(),
        ok.userId());

    return redirectToDashboard(ok.orgId(), "installed=" + urlEncode(success.teamName()));
  }

  // The media type is the calling route's: JSON on install, plain text on the callback.
  private static MutableHttpResponse<String> notConfigured() {
    return HttpResponse.<String>status(HttpStatus.SERVICE_UNAVAILABLE)
        .body("Slack OAuth is not configured on this Arguslog instance.");
  }

  private static HttpResponse<String> text(HttpStatus status, String body) {
    return HttpResponse.<String>status(status).contentType(TEXT_UTF_8).body(body);
  }

  /*
   * Where to drop the user after the callback. The integrations page is org-scoped ({@code
   * /orgs/<slug>/integrations/slack}) so we need the slug — look it up from the orgId that the
   * state token carried. If we don't have an orgId (e.g. Slack returned an error with a missing/bad
   * state) or the org row vanished mid-flow, fall back to the dashboard root so the user at least
   * lands somewhere that exists rather than a 404.
   */
  private HttpResponse<String> redirectToDashboard(@Nullable Long orgId, String query) {
    Optional<Org> org = orgId == null ? Optional.empty() : orgs.findById(orgId);
    String path =
        org.map(o -> "/orgs/" + o.slug() + "/integrations/slack?" + query).orElse("/?" + query);
    URI location = URI.create(props.dashboardBaseUrl() + path);
    return HttpResponse.<String>status(HttpStatus.FOUND)
        .header(HttpHeaders.LOCATION, location.toASCIIString());
  }

  private static String urlEncode(String s) {
    return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
  }
}

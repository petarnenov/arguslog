package org.arguslog.api.slack.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Patch;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.alerts.application.AlertDestinationUseCase;
import org.arguslog.api.alerts.application.AlertDestinationUseCase.DuplicateDestinationException;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.alerts.domain.DestinationKind;
import org.arguslog.api.application.port.ProjectRepository;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.slack.adapter.in.web.dto.SlackWorkspaceDto;
import org.arguslog.api.slack.application.port.SlackWorkspaceRepository;
import org.arguslog.api.slack.application.port.SlackWorkspaceWriteRepository;
import org.arguslog.api.slack.domain.SlackWorkspace;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/*
 * Dashboard-facing CRUD for Slack workspace installs. Sits under {@code /api/v1/orgs/{orgId}/...}
 * so membership is verified and the organization set before any handler runs.
 *
 * <p>The {@link SlackWorkspaceDto} response intentionally <strong>excludes the install
 * token</strong>. Listing the bot token would be a leak — the token never leaves the server except
 * in outbound API calls to Slack.
 *
 * <p>DELETE / PATCH explicitly look the row up via {@link SlackWorkspaceRepository#listForOrg}
 * before mutating, so a caller in org A trying to act on org B's workspace id gets a 404 (not 403 —
 * never confirm a row's existence to a non-member). The downstream {@code deactivate}/{@code
 * setDefaultProject} also set the organization for RLS — defence in depth.
 */
@Requires(property = "arguslog.slack.enabled", value = "true", defaultValue = "true")
@Controller("/api/v1/orgs/{orgId}/integrations/slack/workspaces")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "integrations-slack-controller")
class IntegrationsSlackController {

  private static final Duration TEST_TIMEOUT = Duration.ofSeconds(5);
  private static final Logger log = LoggerFactory.getLogger(IntegrationsSlackController.class);

  private final SlackWorkspaceRepository reads;
  private final SlackWorkspaceWriteRepository writes;
  private final ProjectRepository projects;
  private final AlertDestinationUseCase alertDestinations;
  private final ObjectMapper mapper;
  private final HttpClient http;
  private final CurrentActor actor;

  IntegrationsSlackController(
      SlackWorkspaceRepository reads,
      SlackWorkspaceWriteRepository writes,
      ProjectRepository projects,
      AlertDestinationUseCase alertDestinations,
      ObjectMapper mapper,
      CurrentActor actor) {
    this.reads = reads;
    this.writes = writes;
    this.projects = projects;
    this.alertDestinations = alertDestinations;
    this.mapper = mapper;
    this.actor = actor;
    this.http = HttpClient.newBuilder().connectTimeout(TEST_TIMEOUT).build();
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_7")
  @ApiResponse(responseCode = "200", description = "OK")
  List<SlackWorkspaceDto> list(long orgId) {
    return reads.listForOrg(orgId).stream().map(SlackWorkspaceDto::from).toList();
  }

  /*
   * Manual connect — used by self-hosters who don't want to run the OAuth roundtrip (no public
   * callback URL, no Slack app credentials configured, BYO bot token from an existing Slack app).
   * Caller pastes the bot token + team id + optional incoming-webhook URL; we encrypt the secrets
   * and upsert the row exactly the way the OAuth callback path does.
   *
   * <p>Idempotent on {@code slackTeamId}: re-posting refreshes the token and clears any prior
   * {@code deactivatedAt}, so this is also the "rotate token" entry point.
   */
  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create_7")
  @ApiResponse(responseCode = "200", description = "OK")
  MutableHttpResponse<SlackWorkspaceDto> create(long orgId, @Body ManualConnectBody body) {
    String teamId = trimOrNull(body.slackTeamId());
    String teamName = trimOrNull(body.slackTeamName());
    String botToken = trimOrNull(body.botToken());
    if (teamId == null) throw new InvalidConnectBodyException("slackTeamId is required");
    if (teamName == null) throw new InvalidConnectBodyException("slackTeamName is required");
    if (botToken == null) throw new InvalidConnectBodyException("botToken is required");
    // Slack bot tokens always start with `xoxb-`; reject paste mistakes (e.g. user OAuth `xoxp-`
    // or signing secret) early instead of surfacing a Slack 401 at first dispatch.
    if (!botToken.startsWith("xoxb-")) {
      throw new InvalidConnectBodyException(
          "botToken must be a Slack bot token (starts with xoxb-)");
    }
    String webhookUrl = trimOrNull(body.webhookUrl());
    String webhookChannel = trimOrNull(body.webhookChannel());
    if (webhookUrl != null && !webhookUrl.startsWith("https://hooks.slack.com/")) {
      throw new InvalidConnectBodyException(
          "webhookUrl must be a Slack incoming-webhook URL (https://hooks.slack.com/...)");
    }
    if (body.defaultProjectId() != null) {
      Optional<Long> projectOrg =
          projects.findOrgIdForProject(body.defaultProjectId()).stream().boxed().findFirst();
      if (projectOrg.isEmpty() || projectOrg.get() != orgId) {
        throw new InvalidProjectException(
            "project " + body.defaultProjectId() + " does not belong to this org");
      }
    }
    UUID installedBy = actor.userId();
    SlackWorkspace saved =
        writes.upsert(
            teamId,
            teamName,
            botToken,
            orgId,
            body.defaultProjectId(),
            installedBy,
            webhookUrl,
            webhookChannel);
    return HttpResponse.<SlackWorkspaceDto>status(HttpStatus.CREATED)
        .header(HttpHeaders.LOCATION, String.valueOf(saved.id()))
        .body(SlackWorkspaceDto.from(saved));
  }

  private static String trimOrNull(String s) {
    if (s == null) return null;
    String trimmed = s.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  @Delete("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "delete_5")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> delete(long orgId, long id) {
    SlackWorkspace workspace = findOwnedOrThrow(orgId, id);
    if (workspace.isActive()) {
      writes.deactivate(id);
    }
    // Idempotent — already-deactivated workspaces return 204 the same way.
    return HttpResponse.noContent();
  }

  @Patch("/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "patch")
  @ApiResponse(responseCode = "200", description = "OK")
  SlackWorkspaceDto patch(long orgId, long id, @Body PatchBody body) {
    findOwnedOrThrow(orgId, id);
    if (body.defaultProjectId() != null) {
      // Validate project belongs to the same org — the column has ON DELETE SET NULL but no
      // CHECK against org_id, so we enforce it here.
      Optional<Long> projectOrg =
          projects.findOrgIdForProject(body.defaultProjectId()).stream().boxed().findFirst();
      if (projectOrg.isEmpty() || projectOrg.get() != orgId) {
        throw new InvalidProjectException(
            "project " + body.defaultProjectId() + " does not belong to this org");
      }
    }
    SlackWorkspace updated = writes.setDefaultProject(id, body.defaultProjectId());
    return SlackWorkspaceDto.from(updated);
  }

  /*
   * Creates an Alert Destination of kind SLACK using the workspace's stored incoming-webhook URL.
   * One-click setup: user installs the Slack app → comes back to this page → clicks "Create alert
   * destination" → no copy-paste of the webhook URL required.
   *
   * <p>Returns 422 if the workspace has no captured webhook (legacy row, or installer skipped the
   * channel selector during OAuth). Caller's expected to surface the right UI hint.
   */
  @Post("/{id}/alert-destination")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "createAlertDestination")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<AlertDestinationDto> createAlertDestination(
      long orgId, long id, @Body @Nullable CreateDestinationBody body) {
    SlackWorkspace workspace = findOwnedOrThrow(orgId, id);
    if (!workspace.hasWebhook()) {
      throw new MissingWebhookException(
          "workspace " + id + " has no captured incoming-webhook; reinstall the Slack app");
    }
    String name =
        body != null && body.name() != null && !body.name().isBlank()
            ? body.name().trim()
            : defaultDestinationName(workspace);
    ObjectNode config = mapper.createObjectNode();
    config.put("webhookUrl", workspace.webhookUrl());
    // Idempotent one-click: if the caller already created a destination with this name (eg.
    // they double-clicked the button or hit the API twice), surface the existing row instead
    // of bubbling a 409 to the dashboard. Distinct user-renamed destinations still collide as
    // expected — the duplicate-name guard fires only on exact-name match.
    try {
      AlertDestination created =
          alertDestinations.create(orgId, DestinationKind.SLACK, name, config);
      return HttpResponse.<AlertDestinationDto>status(HttpStatus.CREATED)
          .body(AlertDestinationDto.from(created));
    } catch (DuplicateDestinationException e) {
      AlertDestination existing =
          alertDestinations.list(orgId).stream()
              .filter(d -> d.kind() == DestinationKind.SLACK && name.equals(d.name()))
              .findFirst()
              .orElseThrow(() -> e);
      return HttpResponse.ok(AlertDestinationDto.from(existing));
    }
  }

  private static String defaultDestinationName(SlackWorkspace w) {
    String channel = w.webhookChannel();
    String suffix = channel == null || channel.isBlank() ? "" : " " + channel;
    return "Slack: " + w.slackTeamName() + suffix;
  }

  @Schema(name = "CreateDestinationBody")
  record CreateDestinationBody(String name) {}

  /* Response body for the create-alert-destination endpoint — config is stripped. */
  @Schema(name = "AlertDestinationDto")
  record AlertDestinationDto(long id, long orgId, String kind, String name) {
    static AlertDestinationDto from(AlertDestination d) {
      return new AlertDestinationDto(d.id(), d.orgId(), d.kind().dbValue(), d.name());
    }
  }

  /*
   * Sends a small test message to the workspace's incoming-webhook so the operator can verify
   * "alert lands in the right channel" without firing a real rule. Same wire shape as the worker
   * {@code SlackAlertDispatcher} uses, so a green response here means alert dispatch will work too.
   *
   * <p>Returns 422 when the workspace has no captured webhook URL (legacy install, or manual-
   * connect without a webhook), and 502 when Slack itself rejects the post (revoked webhook, Slack
   * 5xx, network timeout). The 502 carries a fixed text with the HTTP status, never Slack's response
   * body.
   */
  @Post("/{id}/test")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "sendTest")
  @ApiResponse(responseCode = "200", description = "OK")
  TestResultDto sendTest(long orgId, long id) {
    SlackWorkspace workspace = findOwnedOrThrow(orgId, id);
    if (!workspace.hasWebhook()) {
      throw new MissingWebhookException(
          "workspace " + id + " has no captured incoming-webhook; reinstall the Slack app");
    }
    String payload;
    try {
      ObjectNode body = mapper.createObjectNode();
      body.put(
          "text",
          ":wave: Arguslog test message — if you can see this, alert delivery to "
              + (workspace.webhookChannel() == null ? "this channel" : workspace.webhookChannel())
              + " is working.");
      payload = mapper.writeValueAsString(body);
    } catch (JacksonException e) {
      throw failed("could not encode test payload", e);
    }
    java.net.http.HttpRequest req =
        java.net.http.HttpRequest.newBuilder(URI.create(workspace.webhookUrl()))
            .timeout(TEST_TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(java.net.http.HttpRequest.BodyPublishers.ofString(payload))
            .build();
    try {
      java.net.http.HttpResponse<String> resp =
          http.send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
      if (resp.statusCode() / 100 != 2) {
        // The response body never reaches the user or the log: it can echo the webhook URL.
        log.warn("slack test message rejected: HTTP {}", resp.statusCode());
        throw new SlackTestFailedException("Slack returned HTTP " + resp.statusCode());
      }
      return new TestResultDto(true, workspace.webhookChannel());
    } catch (IOException e) {
      throw failed("network error talking to Slack", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new SlackTestFailedException("interrupted while waiting for Slack");
    }
  }

  // The cause's message can carry the webhook URL, so only its class is logged.
  private static SlackTestFailedException failed(String message, Exception cause) {
    log.warn("slack test message failed: {} ({})", message, cause.getClass().getSimpleName());
    return new SlackTestFailedException(message, cause);
  }

  /* Response body for {@code POST /{id}/test}. */
  @Schema(name = "TestResultDto")
  record TestResultDto(@JsonProperty("ok") boolean ok, @JsonProperty("channel") String channel) {}

  static class SlackTestFailedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    SlackTestFailedException(String message) {
      super(message);
    }

    SlackTestFailedException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  static class MissingWebhookException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    MissingWebhookException(String message) {
      super(message);
    }
  }

  private SlackWorkspace findOwnedOrThrow(long orgId, long workspaceId) {
    return reads.listForOrg(orgId).stream()
        .filter(w -> w.id() == workspaceId)
        .findFirst()
        .orElseThrow(() -> AccessException.notFound(workspaceId));
  }

  /* PATCH body — {@code defaultProjectId: null} clears the default; missing field is a no-op. */
  @Schema(name = "PatchBody")
  record PatchBody(Long defaultProjectId) {}

  /*
   * Body for the manual-connect POST. {@code webhookUrl}/{@code webhookChannel} optional — without
   * them the workspace row exists but the one-click "Create alert destination" button stays hidden
   * until the user creates a Slack destination by hand.
   */
  @Schema(name = "ManualConnectBody")
  record ManualConnectBody(
      String slackTeamId,
      String slackTeamName,
      String botToken,
      String webhookUrl,
      String webhookChannel,
      Long defaultProjectId) {}

  static class InvalidConnectBodyException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    InvalidConnectBodyException(String message) {
      super(message);
    }
  }

  static class InvalidProjectException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    InvalidProjectException(String message) {
      super(message);
    }
  }
}

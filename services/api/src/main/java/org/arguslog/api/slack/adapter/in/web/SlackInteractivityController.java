package org.arguslog.api.slack.adapter.in.web;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.arguslog.api.application.IssueTriageUseCase;
import org.arguslog.api.domain.Issue;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.arguslog.api.slack.application.port.SlackWorkspaceRepository;
import org.arguslog.api.slack.domain.SlackWorkspace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/*
 * Handles Block Kit "interactivity" callbacks — every button click in an alert message Slack sent
 * on our behalf round-trips through here. Slack POSTs {@code application/x-www-form- urlencoded}
 * with a single {@code payload=<json>} field, signs the whole body with the same HMAC as slash
 * commands, and expects a 200 within 3 seconds (anything else surfaces an "app didn't respond"
 * toast to the user).
 *
 * <p>Action_id format produced by {@code SlackAlertDispatcher} (worker side): {@code
 * <op>:<issueId>}. The org / project are resolved from the Slack {@code team.id} carried in the
 * payload — same workspace lookup as slash commands.
 *
 * <p>We acknowledge the click with an inline 200 carrying an ephemeral text block; the user sees
 * the confirmation under the alert message. The original alert stays so the team has the audit
 * trail without us having to chase response-url updates.
 */
@Requires(property = "arguslog.slack.enabled", value = "true", defaultValue = "true")
@Controller
@Tag(name = "slack-interactivity-controller")
class SlackInteractivityController {

  private static final Logger log = LoggerFactory.getLogger(SlackInteractivityController.class);

  private final SlackWorkspaceRepository workspaces;
  private final IssueTriageUseCase triage;
  private final ObjectMapper mapper;
  private final HttpClient http;
  private final CurrentOrganization organization;

  @Inject
  SlackInteractivityController(
      SlackWorkspaceRepository workspaces,
      IssueTriageUseCase triage,
      ObjectMapper mapper,
      CurrentOrganization organization) {
    this(workspaces, triage, mapper, organization, HttpClient.newHttpClient());
  }

  /* Test ctor — swap the HTTP client for a WireMock-backed one. */
  SlackInteractivityController(
      SlackWorkspaceRepository workspaces,
      IssueTriageUseCase triage,
      ObjectMapper mapper,
      CurrentOrganization organization,
      HttpClient http) {
    this.workspaces = workspaces;
    this.triage = triage;
    this.mapper = mapper;
    this.organization = organization;
    this.http = http;
  }

  @Post("/api/v1/slack/interactivity")
  @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
  @Produces(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "handle")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<String> handle(HttpRequest<?> request) {
    Optional<String> body = SlackSignatureFilter.verifiedBody(request);
    if (body.isEmpty()) {
      return HttpResponse.unauthorized();
    }

    String payloadJson = extractPayloadField(body.get());
    if (payloadJson == null) {
      log.warn("interactivity payload missing 'payload' field");
      return HttpResponse.badRequest();
    }

    JsonNode payload;
    try {
      payload = mapper.readTree(payloadJson);
    } catch (JacksonException e) {
      log.warn("interactivity payload not valid JSON: {}", e.getMessage());
      return HttpResponse.badRequest();
    }

    String teamId = payload.path("team").path("id").asString("");
    Optional<SlackWorkspace> workspaceOpt = workspaces.findActiveByTeamId(teamId);
    if (workspaceOpt.isEmpty()) {
      log.warn("interactivity for unknown/inactive team {}", teamId);
      return HttpResponse.ok("{\"text\":\"This workspace is no longer connected to Arguslog.\"}");
    }
    SlackWorkspace workspace = workspaceOpt.get();

    JsonNode action = payload.path("actions").path(0);
    String actionId = action.path("action_id").asString("");
    String responseUrl = payload.path("response_url").asString("");

    Result outcome = handleAction(workspace, actionId);
    if (outcome.message != null && !responseUrl.isBlank()) {
      sendEphemeral(responseUrl, outcome.message);
    }
    return HttpResponse.ok();
  }

  private Result handleAction(SlackWorkspace workspace, String actionId) {
    String[] parts = actionId.split(":", 2);
    if (parts.length != 2) return Result.skip();
    String op = parts[0];
    long issueId;
    try {
      issueId = Long.parseLong(parts[1]);
    } catch (NumberFormatException e) {
      return Result.skip();
    }

    Long projectId = workspace.defaultProjectId();
    if (projectId == null) {
      return Result.text(
          "⚠️ No default project set for this workspace — pick one in the dashboard.");
    }

    return organization.runAs(
        workspace.orgId(),
        () ->
            switch (op) {
              case "resolve" ->
                  applyStatus(workspace, projectId, issueId, Issue.Status.RESOLVED, "✅ Resolved");
              case "ignore" ->
                  applyStatus(workspace, projectId, issueId, Issue.Status.IGNORED, "🔕 Ignored");
              case "open" -> Result.skip(); // url-button — Slack handles navigation client-side
              default -> Result.text("Unknown action `" + op + "`.");
            });
  }

  private Result applyStatus(
      SlackWorkspace workspace, long projectId, long issueId, Issue.Status status, String verb) {
    Optional<Issue> updated = triage.updateStatus(workspace.orgId(), projectId, issueId, status);
    if (updated.isEmpty()) {
      return Result.text("Issue #" + issueId + " not found.");
    }
    return Result.text(verb + " issue #" + issueId + ".");
  }

  private void sendEphemeral(String responseUrl, String text) {
    String body =
        "{\"response_type\":\"ephemeral\",\"replace_original\":false,\"text\":"
            + mapper.valueToTree(text)
            + "}";
    var req =
        java.net.http.HttpRequest.newBuilder(URI.create(responseUrl))
            .header("Content-Type", "application/json")
            .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body))
            .build();
    try {
      http.send(req, java.net.http.HttpResponse.BodyHandlers.discarding());
    } catch (IOException | InterruptedException e) {
      if (e instanceof InterruptedException) Thread.currentThread().interrupt();
      log.warn("failed to POST ephemeral confirmation to response_url: {}", e.getMessage());
    }
  }

  /* Extracts {@code payload=...} from a form-urlencoded body; returns null if missing. */
  static String extractPayloadField(String body) {
    if (body == null || body.isEmpty()) return null;
    for (String pair : body.split("&")) {
      int eq = pair.indexOf('=');
      if (eq < 0) continue;
      String key = pair.substring(0, eq);
      if ("payload".equals(key)) {
        return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
      }
    }
    return null;
  }

  private record Result(String message) {
    static Result text(String msg) {
      return new Result(msg);
    }

    static Result skip() {
      return new Result(null);
    }
  }
}

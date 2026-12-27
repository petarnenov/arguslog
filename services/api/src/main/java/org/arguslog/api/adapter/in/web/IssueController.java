package org.arguslog.api.adapter.in.web;

import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Patch;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.adapter.in.web.dto.EventResponse;
import org.arguslog.api.adapter.in.web.dto.IssueAiAnalysisRequest;
import org.arguslog.api.adapter.in.web.dto.IssueAssigneeRequest;
import org.arguslog.api.adapter.in.web.dto.IssueResponse;
import org.arguslog.api.adapter.in.web.dto.IssueStatusRequest;
import org.arguslog.api.adapter.in.web.dto.PageResponse;
import org.arguslog.api.adapter.in.web.issue.BadFilterException;
import org.arguslog.api.application.GetIssueUseCase;
import org.arguslog.api.application.IssueTriageUseCase;
import org.arguslog.api.application.ListIssueEventsUseCase;
import org.arguslog.api.application.ListIssuesUseCase;
import org.arguslog.api.application.ListIssuesUseCase.AssigneeFilter;
import org.arguslog.api.application.ListIssuesUseCase.Query;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.domain.Issue;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.arguslog.api.security.domain.PatScope;
import org.jspecify.annotations.Nullable;

@Controller("/api/v1/projects/{projectId}/issues")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "issue-controller")
class IssueController {

  private final ListIssuesUseCase listIssues;
  private final GetIssueUseCase getIssue;
  private final ListIssueEventsUseCase listEvents;
  private final IssueTriageUseCase triage;
  private final PatScopeGuard scopeGuard;
  private final CurrentActor actor;
  private final CurrentOrganization organization;

  IssueController(
      ListIssuesUseCase listIssues,
      GetIssueUseCase getIssue,
      ListIssueEventsUseCase listEvents,
      IssueTriageUseCase triage,
      PatScopeGuard scopeGuard,
      CurrentActor actor,
      CurrentOrganization organization) {
    this.listIssues = listIssues;
    this.getIssue = getIssue;
    this.listEvents = listEvents;
    this.triage = triage;
    this.scopeGuard = scopeGuard;
    this.actor = actor;
    this.organization = organization;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_10")
  @ApiResponse(responseCode = "200", description = "OK")
  PageResponse<IssueResponse> list(
      @PathVariable long projectId,
      @QueryValue("status") @Nullable String statusParam,
      @QueryValue("level") @Nullable String levelParam,
      @QueryValue("q") @Nullable String searchParam,
      @QueryValue("assignee") @Nullable String assigneeParam,
      @QueryValue @Nullable String cursor,
      @QueryValue(defaultValue = "50") int limit) {

    Optional<Issue.Status> status = parseStatus(statusParam);
    Optional<Issue.Level> level = parseLevel(levelParam);
    Optional<String> searchText =
        Optional.ofNullable(searchParam).map(String::trim).filter(s -> !s.isEmpty());
    Optional<AssigneeFilter> assignee = parseAssignee(assigneeParam);
    var page =
        listIssues.list(
            new Query(
                projectId,
                status,
                level,
                searchText,
                assignee,
                Optional.ofNullable(cursor),
                limit));
    List<IssueResponse> data = page.issues().stream().map(IssueResponse::from).toList();
    return PageResponse.of(data, page.nextCursor().orElse(null));
  }

  @Get("/{issueId}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "getOne")
  @ApiResponse(responseCode = "200", description = "OK")
  IssueResponse getOne(@PathVariable long projectId, @PathVariable long issueId) {
    return getIssue
        .get(projectId, issueId)
        .map(IssueResponse::from)
        .orElseThrow(() -> AccessException.notFound(issueId));
  }

  @Get("/{issueId}/events")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "listEvents")
  @ApiResponse(responseCode = "200", description = "OK")
  PageResponse<EventResponse> listEvents(
      @PathVariable long projectId,
      @PathVariable long issueId,
      @QueryValue @Nullable String cursor,
      @QueryValue(defaultValue = "50") int limit) {

    var page =
        listEvents.list(
            new ListIssueEventsUseCase.Query(
                projectId, issueId, Optional.ofNullable(cursor), limit));
    // The use case answers an unknown issue with an empty page; only then is the lookup repeated to
    // tell "no such issue" (404) from an issue without events (200).
    if (page.events().isEmpty() && cursor == null && getIssue.get(projectId, issueId).isEmpty()) {
      throw AccessException.notFound(issueId);
    }
    List<EventResponse> data = page.events().stream().map(EventResponse::from).toList();
    return PageResponse.of(data, page.nextCursor().orElse(null));
  }

  // Resolve, ignore or reopen. Any member of the project's organization may do this.
  @Patch("/{issueId}")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "updateStatus")
  @ApiResponse(responseCode = "200", description = "OK")
  IssueResponse updateStatus(
      @PathVariable long projectId, @PathVariable long issueId, @Body IssueStatusRequest body) {
    scopeGuard.require(PatScope.ISSUES_WRITE);
    Issue.Status status = parseRequiredStatus(body.status());
    return triage
        .updateStatus(organization.require(), projectId, issueId, status)
        .map(IssueResponse::from)
        .orElseThrow(() -> AccessException.notFound(issueId));
  }

  // A null userId unassigns. The use case requires the assignee to be a member of the project's
  // organization, so outside accounts cannot be attached to an issue.
  @Patch("/{issueId}/assignee")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "updateAssignee")
  @ApiResponse(responseCode = "200", description = "OK")
  IssueResponse updateAssignee(
      @PathVariable long projectId, @PathVariable long issueId, @Body IssueAssigneeRequest body) {
    scopeGuard.require(PatScope.ISSUES_WRITE);
    return triage
        .updateAssignee(organization.require(), projectId, issueId, body.userId())
        .map(IssueResponse::from)
        .orElseThrow(() -> AccessException.notFound(issueId));
  }

  // Write-back of the auto-triage agent. It stores a suggestion only: status and assignee stay a
  // human decision.
  @Patch("/{issueId}/ai-analysis")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "attachAiAnalysis")
  @ApiResponse(responseCode = "200", description = "OK")
  IssueResponse attachAiAnalysis(
      @PathVariable long projectId, @PathVariable long issueId, @Body IssueAiAnalysisRequest body) {
    scopeGuard.require(PatScope.ISSUES_WRITE);
    return triage
        .attachAiAnalysis(organization.require(), projectId, issueId, body.analysis(), body.model())
        .map(IssueResponse::from)
        .orElseThrow(() -> AccessException.notFound(issueId));
  }

  private static Issue.Status parseRequiredStatus(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new BadFilterException(
          "status", "(empty)", "must be one of: unresolved, resolved, ignored");
    }
    try {
      return Issue.Status.fromString(raw);
    } catch (IllegalArgumentException e) {
      throw new BadFilterException("status", raw, "must be one of: unresolved, resolved, ignored");
    }
  }

  private static Optional<Issue.Status> parseStatus(@Nullable String raw) {
    if (raw == null || raw.isBlank()) return Optional.empty();
    try {
      return Optional.of(Issue.Status.fromString(raw));
    } catch (IllegalArgumentException e) {
      throw new BadFilterException("status", raw, "must be one of: unresolved, resolved, ignored");
    }
  }

  // ?assignee= accepts "none" (unassigned only), "me" (the caller) or a user UUID. Empty or
  // missing means no assignee constraint.
  private Optional<AssigneeFilter> parseAssignee(@Nullable String raw) {
    if (raw == null) return Optional.empty();
    String value = raw.trim();
    if (value.isEmpty() || "all".equalsIgnoreCase(value)) return Optional.empty();
    if ("none".equalsIgnoreCase(value) || "unassigned".equalsIgnoreCase(value)) {
      return Optional.of(AssigneeFilter.UNASSIGNED);
    }
    if ("me".equalsIgnoreCase(value)) {
      return Optional.of(new AssigneeFilter.User(actor.userId()));
    }
    try {
      return Optional.of(new AssigneeFilter.User(UUID.fromString(value)));
    } catch (IllegalArgumentException e) {
      throw new BadFilterException(
          "assignee", raw, "must be a user UUID, 'me', 'none', or omitted");
    }
  }

  private static Optional<Issue.Level> parseLevel(@Nullable String raw) {
    if (raw == null || raw.isBlank()) return Optional.empty();
    try {
      return Optional.of(Issue.Level.fromString(raw));
    } catch (IllegalArgumentException e) {
      throw new BadFilterException(
          "level", raw, "must be one of: fatal, error, warning, info, debug");
    }
  }
}

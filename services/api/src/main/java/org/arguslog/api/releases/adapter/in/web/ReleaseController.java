package org.arguslog.api.releases.adapter.in.web;

import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.util.List;
import org.arguslog.api.adapter.in.web.dto.IssueResponse;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.releases.adapter.in.web.dto.ReleaseRequest;
import org.arguslog.api.releases.adapter.in.web.dto.ReleaseResponse;
import org.arguslog.api.releases.application.IssuesByReleaseUseCase;
import org.arguslog.api.releases.application.ReleaseUseCase;
import org.arguslog.api.releases.domain.Release;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.domain.PatScope;

@Controller("/api/v1/projects/{projectId}/releases")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "release-controller")
class ReleaseController {

  private final ReleaseUseCase useCase;
  private final IssuesByReleaseUseCase issuesByRelease;
  private final PatScopeGuard scopeGuard;

  ReleaseController(
      ReleaseUseCase useCase, IssuesByReleaseUseCase issuesByRelease, PatScopeGuard scopeGuard) {
    this.useCase = useCase;
    this.issuesByRelease = issuesByRelease;
    this.scopeGuard = scopeGuard;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list")
  @ApiResponse(responseCode = "200", description = "OK")
  List<ReleaseResponse> list(@PathVariable long projectId) {
    return useCase.list(projectId).stream().map(ReleaseResponse::from).toList();
  }

  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create")
  @ApiResponse(
      responseCode = "200",
      description = "OK",
      content = @Content(schema = @Schema(implementation = ReleaseResponse.class)))
  MutableHttpResponse<ReleaseResponse> create(
      @PathVariable long projectId, @Body ReleaseRequest body) {
    scopeGuard.require(PatScope.RELEASES_WRITE);
    Release created = useCase.create(projectId, body.toInput());
    return HttpResponse.created(
        ReleaseResponse.from(created), URI.create(String.valueOf(created.id())));
  }

  @Get("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "get")
  @ApiResponse(responseCode = "200", description = "OK")
  ReleaseResponse get(@PathVariable long projectId, @PathVariable long id) {
    return useCase
        .get(projectId, id)
        .map(ReleaseResponse::from)
        .orElseThrow(() -> AccessException.notFound(id));
  }

  @Put("/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "update")
  @ApiResponse(responseCode = "200", description = "OK")
  ReleaseResponse update(
      @PathVariable long projectId, @PathVariable long id, @Body ReleaseRequest body) {
    scopeGuard.require(PatScope.RELEASES_WRITE);
    Release updated = useCase.update(projectId, id, body.toInput());
    return ReleaseResponse.from(updated);
  }

  @Delete("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "delete")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> delete(@PathVariable long projectId, @PathVariable long id) {
    scopeGuard.require(PatScope.RELEASES_WRITE);
    if (!useCase.delete(projectId, id)) {
      throw AccessException.notFound(id);
    }
    return HttpResponse.noContent();
  }

  // Issues whose first_seen_release_id equals this release — the regression-watchlist surface.
  // Empty list when nothing new shipped under this release. 404 when the release id doesn't exist
  // under the project.
  @Get("/{id}/issues")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "issuesIntroducedInRelease")
  @ApiResponse(responseCode = "200", description = "OK")
  List<IssueResponse> issuesIntroducedInRelease(
      @PathVariable long projectId, @PathVariable long id) {
    return issuesByRelease.list(projectId, id).stream().map(IssueResponse::from).toList();
  }
}

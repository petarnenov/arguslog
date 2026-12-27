package org.arguslog.api.adapter.in.web;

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
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.arguslog.api.adapter.in.web.dto.OrgRequest;
import org.arguslog.api.adapter.in.web.dto.OrgResponse;
import org.arguslog.api.application.OrgUseCase;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.domain.Org;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.security.domain.PatScope;

@Controller("/api/v1/orgs")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "org-controller")
class OrgController {

  private final OrgUseCase useCase;
  private final PatScopeGuard scopeGuard;
  private final CurrentActor actor;

  OrgController(OrgUseCase useCase, PatScopeGuard scopeGuard, CurrentActor actor) {
    this.useCase = useCase;
    this.scopeGuard = scopeGuard;
    this.actor = actor;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "listMine")
  @ApiResponse(responseCode = "200", description = "OK")
  List<OrgResponse> listMine() {
    return useCase.listForUser(actor.userId()).stream().map(OrgResponse::from).toList();
  }

  // Creates an org with the caller as owner. A dashboard session's user row is provisioned earlier
  // in the request; an access token requires an existing user row by definition.
  // The answer is 201; the published document has always declared 200.
  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create_4")
  @ApiResponse(
      responseCode = "200",
      description = "OK",
      content = @Content(schema = @Schema(implementation = OrgResponse.class)))
  MutableHttpResponse<OrgResponse> create(@Body OrgRequest body) {
    scopeGuard.require(PatScope.ORGS_WRITE);
    Org created = useCase.create(actor.userId(), body.name());
    return HttpResponse.<OrgResponse>status(HttpStatus.CREATED)
        .header(HttpHeaders.LOCATION, String.valueOf(created.id()))
        .body(OrgResponse.from(created));
  }

  // Renames the display name only. The slug is preserved so URLs and DSNs stay valid. Owner-only.
  @Patch("/{orgId}")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "rename")
  @ApiResponse(responseCode = "200", description = "OK")
  OrgResponse rename(@PathVariable long orgId, @Body OrgRequest body) {
    scopeGuard.require(PatScope.ORGS_WRITE);
    UUID actorId = actor.userId();
    return useCase
        .rename(actorId, orgId, body.name())
        .map(OrgResponse::from)
        .orElseThrow(() -> AccessException.notFound(orgId));
  }

  // Hard delete, owner-only; non-owners get 403 (non-members already got 404 from the access
  // filter). Cascades to every project, issue, event, key, destination, rule and release.
  @Delete("/{orgId}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "delete_3")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> delete(@PathVariable long orgId) {
    scopeGuard.require(PatScope.ORGS_WRITE);
    if (!useCase.delete(actor.userId(), orgId)) {
      throw AccessException.notFound(orgId);
    }
    return HttpResponse.noContent();
  }
}

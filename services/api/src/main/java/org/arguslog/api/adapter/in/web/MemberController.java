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
import org.arguslog.api.adapter.in.web.dto.MemberInviteRequest;
import org.arguslog.api.adapter.in.web.dto.MemberResponse;
import org.arguslog.api.adapter.in.web.dto.MemberRoleUpdateRequest;
import org.arguslog.api.application.MemberUseCase;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.domain.Member;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.security.domain.PatScope;

@Controller("/api/v1/orgs/{orgId}/members")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "member-controller")
class MemberController {

  private final MemberUseCase useCase;
  private final PatScopeGuard scopeGuard;
  private final CurrentActor actor;

  MemberController(MemberUseCase useCase, PatScopeGuard scopeGuard, CurrentActor actor) {
    this.useCase = useCase;
    this.scopeGuard = scopeGuard;
    this.actor = actor;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_5")
  @ApiResponse(responseCode = "200", description = "OK")
  List<MemberResponse> list(@PathVariable long orgId) {
    return useCase.list(orgId).stream().map(MemberResponse::from).toList();
  }

  // The answer is 201; the published document has always declared 200.
  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "invite")
  @ApiResponse(
      responseCode = "200",
      description = "OK",
      content = @Content(schema = @Schema(implementation = MemberResponse.class)))
  MutableHttpResponse<MemberResponse> invite(
      @PathVariable long orgId, @Body MemberInviteRequest body) {
    scopeGuard.require(PatScope.ORGS_WRITE);
    Member created = useCase.invite(actor.userId(), orgId, body.email(), body.role());
    return HttpResponse.<MemberResponse>status(HttpStatus.CREATED)
        .header(HttpHeaders.LOCATION, created.userId().toString())
        .body(MemberResponse.from(created));
  }

  @Patch("/{userId}")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "changeRole")
  @ApiResponse(responseCode = "200", description = "OK")
  MemberResponse changeRole(
      @PathVariable long orgId, @PathVariable UUID userId, @Body MemberRoleUpdateRequest body) {
    scopeGuard.require(PatScope.ORGS_WRITE);
    return MemberResponse.from(useCase.changeRole(actor.userId(), orgId, userId, body.role()));
  }

  @Delete("/{userId}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "remove")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> remove(@PathVariable long orgId, @PathVariable UUID userId) {
    scopeGuard.require(PatScope.ORGS_WRITE);
    useCase.remove(actor.userId(), orgId, userId);
    return HttpResponse.noContent();
  }
}

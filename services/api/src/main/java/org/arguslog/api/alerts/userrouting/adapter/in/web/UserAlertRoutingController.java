package org.arguslog.api.alerts.userrouting.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonProperty;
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
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.arguslog.api.alerts.userrouting.application.UserAlertRoutingService;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.application.port.CurrentActor;

/*
 * Per-user alert routing overrides. Every method binds to the current user, so one user cannot see
 * or change another's routing, even within the same organization.
 */
@Controller("/api/v1/orgs/{orgId}/me/alert-routing")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "user-alert-routing-controller")
class UserAlertRoutingController {

  private final UserAlertRoutingService service;
  private final CurrentActor actor;

  UserAlertRoutingController(UserAlertRoutingService service, CurrentActor actor) {
    this.service = service;
    this.actor = actor;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_6")
  @ApiResponse(responseCode = "200", description = "OK")
  List<UserAlertRoutingResponse> list(long orgId) {
    UUID userId = actor.userId();
    return service.listMine(orgId, userId).stream().map(UserAlertRoutingResponse::from).toList();
  }

  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create_6")
  @ApiResponse(responseCode = "200", description = "OK")
  MutableHttpResponse<UserAlertRoutingResponse> create(
      long orgId, @Body UserAlertRoutingRequest body) {
    UUID userId = actor.userId();
    if (body.destinationId() == null) {
      throw new InvalidRoutingRequestException("destinationId is required");
    }
    Mode mode;
    try {
      mode = Mode.fromString(body.mode());
    } catch (IllegalArgumentException e) {
      throw new InvalidRoutingRequestException("mode must be 'additive' or 'replace'");
    }
    UserAlertRoutingOverride created =
        service.create(orgId, userId, body.projectId(), body.destinationId(), mode);
    return HttpResponse.<UserAlertRoutingResponse>status(HttpStatus.CREATED)
        .header(HttpHeaders.LOCATION, String.valueOf(created.id()))
        .body(UserAlertRoutingResponse.from(created));
  }

  @Patch("/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "update_4")
  @ApiResponse(responseCode = "200", description = "OK")
  UserAlertRoutingResponse update(long orgId, long id, @Body UserAlertRoutingRequest body) {
    UUID userId = actor.userId();
    if (body.destinationId() == null) {
      throw new InvalidRoutingRequestException("destinationId is required");
    }
    Mode mode;
    try {
      mode = Mode.fromString(body.mode());
    } catch (IllegalArgumentException e) {
      throw new InvalidRoutingRequestException("mode must be 'additive' or 'replace'");
    }
    return service
        .update(orgId, userId, id, body.projectId(), body.destinationId(), mode)
        .map(UserAlertRoutingResponse::from)
        .orElseThrow(() -> AccessException.notFound(id));
  }

  @Delete("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "delete_4")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> delete(long orgId, long id) {
    UUID userId = actor.userId();
    if (!service.delete(orgId, userId, id)) {
      throw AccessException.notFound(id);
    }
    return HttpResponse.noContent();
  }

  @Schema(name = "UserAlertRoutingRequest")
  record UserAlertRoutingRequest(
      @JsonProperty("projectId") Long projectId,
      @JsonProperty("destinationId") Long destinationId,
      @JsonProperty("mode") String mode) {}

  @Schema(name = "UserAlertRoutingResponse")
  record UserAlertRoutingResponse(
      @JsonProperty("id") long id,
      @JsonProperty("orgId") long orgId,
      @JsonProperty("userId") UUID userId,
      @JsonProperty("projectId") Long projectId,
      @JsonProperty("destinationId") long destinationId,
      @JsonProperty("mode") String mode,
      @JsonProperty("createdAt") Instant createdAt) {

    static UserAlertRoutingResponse from(UserAlertRoutingOverride o) {
      return new UserAlertRoutingResponse(
          o.id(),
          o.orgId(),
          o.userId(),
          o.projectId(),
          o.destinationId(),
          o.mode().dbValue(),
          o.createdAt());
    }
  }

  static class InvalidRoutingRequestException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    InvalidRoutingRequestException(String message) {
      super(message);
    }
  }
}

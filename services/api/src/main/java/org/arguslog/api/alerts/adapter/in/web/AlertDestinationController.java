package org.arguslog.api.alerts.adapter.in.web;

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
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.arguslog.api.alerts.adapter.in.web.dto.AlertDestinationEnabledRequest;
import org.arguslog.api.alerts.adapter.in.web.dto.AlertDestinationRequest;
import org.arguslog.api.alerts.adapter.in.web.dto.AlertDestinationResponse;
import org.arguslog.api.alerts.application.AlertDestinationTester;
import org.arguslog.api.alerts.application.AlertDestinationUseCase;
import org.arguslog.api.alerts.application.AlertDestinationUseCase.InvalidDestinationConfigException;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.alerts.domain.DestinationKind;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.domain.PatScope;

@Controller("/api/v1/orgs/{orgId}/alert-destinations")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "alert-destination-controller")
class AlertDestinationController {

  private final AlertDestinationUseCase useCase;
  private final AlertDestinationTester tester;
  private final PatScopeGuard scopes;

  AlertDestinationController(
      AlertDestinationUseCase useCase, AlertDestinationTester tester, PatScopeGuard scopes) {
    this.useCase = useCase;
    this.tester = tester;
    this.scopes = scopes;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_8")
  @ApiResponse(responseCode = "200", description = "OK")
  List<AlertDestinationResponse> list(long orgId) {
    return useCase.list(orgId).stream().map(AlertDestinationResponse::from).toList();
  }

  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create_8")
  @ApiResponse(responseCode = "200", description = "OK")
  MutableHttpResponse<AlertDestinationResponse> create(
      long orgId, @Body AlertDestinationRequest body) {
    scopes.require(PatScope.ALERTS_WRITE);
    DestinationKind kind = parseKind(body.kind());
    AlertDestination created = useCase.create(orgId, kind, body.name(), body.config());
    return HttpResponse.<AlertDestinationResponse>status(HttpStatus.CREATED)
        .header(HttpHeaders.LOCATION, String.valueOf(created.id()))
        .body(AlertDestinationResponse.from(created));
  }

  @Get("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "get_2")
  @ApiResponse(responseCode = "200", description = "OK")
  AlertDestinationResponse get(long orgId, long id) {
    return useCase
        .get(orgId, id)
        .map(AlertDestinationResponse::from)
        .orElseThrow(() -> AccessException.notFound(id));
  }

  @Put("/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "update_2")
  @ApiResponse(responseCode = "200", description = "OK")
  AlertDestinationResponse update(long orgId, long id, @Body AlertDestinationRequest body) {
    scopes.require(PatScope.ALERTS_WRITE);
    return useCase
        .update(orgId, id, body.name(), body.config())
        .map(AlertDestinationResponse::from)
        .orElseThrow(() -> AccessException.notFound(id));
  }

  // Pauses or resumes any destination kind without re-sending its secret config.
  @Patch("/{id}/enabled")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "setEnabled")
  @ApiResponse(responseCode = "200", description = "OK")
  AlertDestinationResponse setEnabled(
      long orgId, long id, @Body AlertDestinationEnabledRequest body) {
    scopes.require(PatScope.ALERTS_WRITE);
    if (body.enabled() == null) {
      throw new InvalidDestinationConfigException("body must contain a boolean 'enabled' field");
    }
    return useCase
        .setEnabled(orgId, id, body.enabled())
        .map(AlertDestinationResponse::from)
        .orElseThrow(() -> AccessException.notFound(id));
  }

  @Delete("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "delete_2")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> delete(long orgId, long id) {
    scopes.require(PatScope.ALERTS_WRITE);
    if (!useCase.delete(orgId, id)) {
      throw AccessException.notFound(id);
    }
    return HttpResponse.noContent();
  }

  // Sends one test message in the wire format the worker uses when an alert fires.
  @Post("/{id}/test")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "sendTest_1")
  @ApiResponse(responseCode = "200", description = "OK")
  TestResultResponse sendTest(long orgId, long id) {
    AlertDestination destination =
        useCase.get(orgId, id).orElseThrow(() -> AccessException.notFound(id));
    AlertDestinationTester.Result result = tester.sendTest(destination);
    return new TestResultResponse(result.ok(), result.target(), destination.kind().dbValue());
  }

  @Schema(name = "TestResultResponse")
  record TestResultResponse(boolean ok, String target, String kind) {}

  private static DestinationKind parseKind(String raw) {
    try {
      return DestinationKind.fromString(raw);
    } catch (IllegalArgumentException e) {
      throw new InvalidDestinationConfigException(
          "kind must be one of: telegram, email, slack, webhook, github_issue");
    }
  }
}

package org.arguslog.api.alerts.adapter.in.web;

import io.micronaut.core.convert.exceptions.ConversionErrorException;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Error;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.server.exceptions.response.ErrorContext;
import io.micronaut.http.server.exceptions.response.ErrorResponseProcessor;
import io.micronaut.json.JsonSyntaxException;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.web.router.exceptions.UnsatisfiedBodyRouteException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Set;
import org.arguslog.api.alerts.adapter.in.web.dto.AlertRuleRequest;
import org.arguslog.api.alerts.adapter.in.web.dto.AlertRuleResponse;
import org.arguslog.api.alerts.application.AlertRuleUseCase;
import org.arguslog.api.alerts.domain.AlertRule;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.problem.ProblemResponses;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.domain.PatScope;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Controller("/api/v1/projects/{projectId}/alert-rules")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "alert-rule-controller")
class AlertRuleController {

  private static final Set<String> PATH_VARIABLES = Set.of("projectId", "id");

  private final AlertRuleUseCase useCase;
  private final PatScopeGuard scopes;
  private final ObjectMapper mapper;
  private final ErrorResponseProcessor<?> errorResponses;

  AlertRuleController(
      AlertRuleUseCase useCase,
      PatScopeGuard scopes,
      ObjectMapper mapper,
      ErrorResponseProcessor<?> errorResponses) {
    this.useCase = useCase;
    this.scopes = scopes;
    this.mapper = mapper;
    this.errorResponses = errorResponses;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_3")
  @ApiResponse(responseCode = "200", description = "OK")
  List<AlertRuleResponse> list(long projectId) {
    return useCase.list(projectId).stream().map(r -> AlertRuleResponse.from(r, mapper)).toList();
  }

  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create_3")
  @ApiResponse(responseCode = "200", description = "OK")
  MutableHttpResponse<AlertRuleResponse> create(long projectId, @Body AlertRuleRequest body) {
    scopes.require(PatScope.ALERTS_WRITE);
    AlertRule created =
        useCase.create(
            projectId,
            body.name(),
            body.toRuleConditions(),
            body.toRuleActions(),
            body.throttleOrDefault(),
            body.enabledOrDefault());
    return HttpResponse.<AlertRuleResponse>status(HttpStatus.CREATED)
        .header(HttpHeaders.LOCATION, String.valueOf(created.id()))
        .body(AlertRuleResponse.from(created, mapper));
  }

  @Get("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "get_1")
  @ApiResponse(responseCode = "200", description = "OK")
  AlertRuleResponse get(long projectId, long id) {
    return useCase
        .get(projectId, id)
        .map(r -> AlertRuleResponse.from(r, mapper))
        .orElseThrow(() -> AccessException.notFound(id));
  }

  @Put("/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "update_1")
  @ApiResponse(responseCode = "200", description = "OK")
  AlertRuleResponse update(long projectId, long id, @Body AlertRuleRequest body) {
    scopes.require(PatScope.ALERTS_WRITE);
    return useCase
        .update(
            projectId,
            id,
            body.name(),
            body.toRuleConditions(),
            body.toRuleActions(),
            body.throttleOrDefault(),
            body.enabledOrDefault())
        .map(r -> AlertRuleResponse.from(r, mapper))
        .orElseThrow(() -> AccessException.notFound(id));
  }

  @Delete("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "delete_1")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> delete(long projectId, long id) {
    scopes.require(PatScope.ALERTS_WRITE);
    if (!useCase.delete(projectId, id)) {
      throw AccessException.notFound(id);
    }
    return HttpResponse.noContent();
  }

  @Error(exception = JsonSyntaxException.class)
  HttpResponse<?> malformedJson(HttpRequest<?> request) {
    return malformedPayload(request);
  }

  // A value of the wrong type, such as text where a number belongs.
  @Error(exception = JacksonException.class)
  HttpResponse<?> mistypedValue(HttpRequest<?> request) {
    return malformedPayload(request);
  }

  @Error(exception = UnsatisfiedBodyRouteException.class)
  HttpResponse<?> missingBody(HttpRequest<?> request) {
    return malformedPayload(request);
  }

  // The same exception reports an unreadable path variable, which keeps the API's default answer.
  @Error(exception = ConversionErrorException.class)
  HttpResponse<?> unreadableValue(HttpRequest<?> request, ConversionErrorException e) {
    if (PATH_VARIABLES.contains(e.getArgument().getName())) {
      return errorResponses.processResponse(
          ErrorContext.builder(request).cause(e).build(), HttpResponse.badRequest());
    }
    return malformedPayload(request);
  }

  private static HttpResponse<?> malformedPayload(HttpRequest<?> request) {
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_REQUEST,
        "invalid-alert-rule",
        "Malformed alert rule payload",
        "request body does not match the alert rule schema — see the OpenAPI spec for"
            + " AlertRuleRequest");
  }
}

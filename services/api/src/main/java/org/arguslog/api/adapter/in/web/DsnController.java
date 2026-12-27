package org.arguslog.api.adapter.in.web;

import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.arguslog.api.adapter.in.web.dto.DsnResponse;
import org.arguslog.api.adapter.in.web.dto.DsnSummaryResponse;
import org.arguslog.api.application.DsnUseCase;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.domain.Dsn;
import org.arguslog.api.security.domain.PatScope;

@Controller("/api/v1/projects/{projectId}/keys")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "dsn-controller")
class DsnController {

  private final DsnUseCase useCase;
  private final PatScopeGuard scopeGuard;
  private final String ingestHost;

  DsnController(
      DsnUseCase useCase,
      PatScopeGuard scopeGuard,
      @Value("${arguslog.ingest.public-host:`http://localhost:8080`}") String ingestHost) {
    this.useCase = useCase;
    this.scopeGuard = scopeGuard;
    this.ingestHost = ingestHost;
  }

  // Listing returns DSN metadata only, never the full dsn string: the secret-shaped value is shown
  // exactly once, at creation. includeRevoked extends the list with revoked keys (active first);
  // the default stays active-only so SDK consumers cannot pick up a stale row.
  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_2")
  @ApiResponse(responseCode = "200", description = "OK")
  List<DsnSummaryResponse> list(
      @PathVariable long projectId, @QueryValue(defaultValue = "false") boolean includeRevoked) {
    List<Dsn> rows = includeRevoked ? useCase.listAll(projectId) : useCase.list(projectId);
    return rows.stream().map(DsnSummaryResponse::from).toList();
  }

  // The answer is 201; the published document has always declared 200.
  @Post
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create_2")
  @ApiResponse(
      responseCode = "200",
      description = "OK",
      content = @Content(schema = @Schema(implementation = DsnResponse.class)))
  MutableHttpResponse<DsnResponse> create(@PathVariable long projectId) {
    scopeGuard.require(PatScope.PROJECTS_WRITE);
    Dsn created = useCase.create(projectId);
    return HttpResponse.<DsnResponse>status(HttpStatus.CREATED)
        .header(HttpHeaders.LOCATION, String.valueOf(created.id()))
        .body(DsnResponse.from(created, ingestHost));
  }

  @Delete("/{keyId}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "revoke")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> revoke(@PathVariable long projectId, @PathVariable long keyId) {
    scopeGuard.require(PatScope.PROJECTS_WRITE);
    useCase.revoke(projectId, keyId);
    return HttpResponse.noContent();
  }
}

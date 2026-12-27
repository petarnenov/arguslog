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
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.util.List;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.releases.adapter.in.web.dto.SourceMapArtifactRequest;
import org.arguslog.api.releases.adapter.in.web.dto.SourceMapArtifactResponse;
import org.arguslog.api.releases.adapter.in.web.dto.SourceMapUploadResponse;
import org.arguslog.api.releases.application.SourceMapArtifactUseCase;
import org.arguslog.api.releases.application.SourceMapArtifactUseCase.CreatedUpload;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.domain.PatScope;

@Controller("/api/v1/projects/{projectId}/releases/{releaseId}/sourcemaps")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "source-map-artifact-controller")
class SourceMapArtifactController {

  private final SourceMapArtifactUseCase useCase;
  private final PatScopeGuard scopeGuard;

  SourceMapArtifactController(SourceMapArtifactUseCase useCase, PatScopeGuard scopeGuard) {
    this.useCase = useCase;
    this.scopeGuard = scopeGuard;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_1")
  @ApiResponse(responseCode = "200", description = "OK")
  List<SourceMapArtifactResponse> list(@PathVariable long projectId, @PathVariable long releaseId) {
    return useCase.list(projectId, releaseId).stream()
        .map(SourceMapArtifactResponse::from)
        .toList();
  }

  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create_1")
  @ApiResponse(
      responseCode = "200",
      description = "OK",
      content = @Content(schema = @Schema(implementation = SourceMapUploadResponse.class)))
  MutableHttpResponse<SourceMapUploadResponse> create(
      @PathVariable long projectId,
      @PathVariable long releaseId,
      @Body SourceMapArtifactRequest body) {
    scopeGuard.require(PatScope.SOURCEMAPS_WRITE);
    CreatedUpload created =
        useCase.create(projectId, releaseId, body.originalPath(), body.sha256(), body.sizeBytes());
    return HttpResponse.created(
        SourceMapUploadResponse.from(created), URI.create(String.valueOf(created.artifact().id())));
  }

  @Delete("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "delete_6")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> delete(
      @PathVariable long projectId, @PathVariable long releaseId, @PathVariable long id) {
    scopeGuard.require(PatScope.SOURCEMAPS_WRITE);
    if (!useCase.delete(projectId, releaseId, id)) {
      throw AccessException.notFound(id);
    }
    return HttpResponse.noContent();
  }
}

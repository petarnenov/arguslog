package org.arguslog.api.adapter.in.web;

import io.micronaut.context.annotation.Value;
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
import java.util.Map;
import java.util.UUID;
import org.arguslog.api.adapter.in.web.dto.GitBranchResponse;
import org.arguslog.api.adapter.in.web.dto.ProjectCreateResponse;
import org.arguslog.api.adapter.in.web.dto.ProjectRenameRequest;
import org.arguslog.api.adapter.in.web.dto.ProjectRequest;
import org.arguslog.api.adapter.in.web.dto.ProjectResponse;
import org.arguslog.api.adapter.in.web.project.GitBranchesException;
import org.arguslog.api.adapter.out.git.GitPublicClient;
import org.arguslog.api.adapter.out.git.GitPublicClient.BranchListResult;
import org.arguslog.api.application.DsnUseCase;
import org.arguslog.api.application.ProjectUseCase;
import org.arguslog.api.application.ProjectUseCase.InvalidProjectException;
import org.arguslog.api.application.dto.ProjectStats;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.domain.Dsn;
import org.arguslog.api.domain.GitProvider;
import org.arguslog.api.domain.Project;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.security.domain.PatScope;
import org.jspecify.annotations.Nullable;

@Controller("/api/v1/orgs/{orgId}/projects")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "project-controller")
class ProjectController {

  private final ProjectUseCase useCase;
  private final DsnUseCase dsnUseCase;
  private final GitPublicClient git;
  private final PatScopeGuard scopeGuard;
  private final CurrentActor actor;
  private final String ingestHost;

  ProjectController(
      ProjectUseCase useCase,
      DsnUseCase dsnUseCase,
      GitPublicClient git,
      PatScopeGuard scopeGuard,
      CurrentActor actor,
      @Value("${arguslog.ingest.public-host:`http://localhost:8080`}") String ingestHost) {
    this.useCase = useCase;
    this.dsnUseCase = dsnUseCase;
    this.git = git;
    this.scopeGuard = scopeGuard;
    this.actor = actor;
    this.ingestHost = ingestHost;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_4")
  @ApiResponse(responseCode = "200", description = "OK")
  List<ProjectResponse> list(@PathVariable long orgId) {
    List<Project> projects = useCase.list(orgId);
    Map<Long, ProjectStats> stats = useCase.statsForOrg(orgId);
    return projects.stream().map(p -> ProjectResponse.from(p, stats.get(p.id()))).toList();
  }

  // Creates the project and mints its first DSN in one round-trip, so onboarding never leaves an
  // orphan project behind. The full DSN is visible exactly once, here.
  // The answer is 201; the published document has always declared 200.
  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create_5")
  @ApiResponse(
      responseCode = "200",
      description = "OK",
      content = @Content(schema = @Schema(implementation = ProjectCreateResponse.class)))
  MutableHttpResponse<ProjectCreateResponse> create(
      @PathVariable long orgId, @Body ProjectRequest body) {
    scopeGuard.require(PatScope.PROJECTS_WRITE);
    GitProvider provider = parseProvider(body.gitProvider());
    Project created = useCase.create(orgId, body.name(), body.platform(), provider, body.gitRepo());
    Dsn dsn = dsnUseCase.create(created.id());
    return HttpResponse.<ProjectCreateResponse>status(HttpStatus.CREATED)
        .header(HttpHeaders.LOCATION, String.valueOf(created.id()))
        .body(ProjectCreateResponse.from(created, dsn, ingestHost));
  }

  @Get("/{projectId}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "get_3")
  @ApiResponse(responseCode = "200", description = "OK")
  ProjectResponse get(@PathVariable long orgId, @PathVariable long projectId) {
    return ProjectResponse.from(requireProject(orgId, projectId));
  }

  // Partial update of the display name and/or the Git repo link. A null field means "leave
  // unchanged"; empty strings for both gitProvider and gitRepo clear the link. Owner/admin only.
  @Patch("/{projectId}")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "update_3")
  @ApiResponse(responseCode = "200", description = "OK")
  ProjectResponse update(
      @PathVariable long orgId, @PathVariable long projectId, @Body ProjectRenameRequest body) {
    scopeGuard.require(PatScope.PROJECTS_WRITE);
    UUID actorId = actor.userId();
    Project current = null;
    if (body.name() != null) {
      current =
          useCase
              .rename(actorId, orgId, projectId, body.name())
              .orElseThrow(() -> AccessException.notFound(projectId));
    }
    // Either field present means the caller wants to touch the Git link. One set and the other
    // null is rejected by the use case with a 400.
    if (body.gitProvider() != null || body.gitRepo() != null) {
      GitProvider provider = parseProvider(body.gitProvider());
      current =
          useCase
              .updateGitRepo(actorId, orgId, projectId, provider, body.gitRepo())
              .orElseThrow(() -> AccessException.notFound(projectId));
    }
    if (current == null) {
      // A PATCH with every field null returns the current state rather than a 400.
      current = requireProject(orgId, projectId);
    }
    return ProjectResponse.from(current);
  }

  // Proxies the Git provider's public branches API for the "Create release" dropdown. No
  // authentication is sent: public repositories only.
  @Get("/{projectId}/git/branches")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "listGitBranches")
  @ApiResponse(responseCode = "200", description = "OK")
  List<GitBranchResponse> listGitBranches(@PathVariable long orgId, @PathVariable long projectId) {
    scopeGuard.require(PatScope.PROJECTS_READ);
    Project project = requireProject(orgId, projectId);
    GitProvider provider = project.gitProvider();
    String repo = project.gitRepo();
    if (provider == null || repo == null || repo.isBlank()) {
      throw GitBranchesException.repositoryMissing();
    }
    BranchListResult result = git.listBranches(provider, repo);
    if (result instanceof BranchListResult.Ok ok) {
      return ok.branches().stream().map(b -> new GitBranchResponse(b.name(), b.sha())).toList();
    }
    if (result instanceof BranchListResult.NotFound) {
      throw GitBranchesException.repositoryNotFound(provider, repo);
    }
    if (result instanceof BranchListResult.RateLimited limited) {
      throw GitBranchesException.rateLimited(provider, limited.resetAt());
    }
    if (result instanceof BranchListResult.TransportError error) {
      throw GitBranchesException.upstream(provider, error.message());
    }
    // Defensive: the branches above cover the sealed result.
    throw GitBranchesException.upstream(provider, "unknown_result");
  }

  // Soft archive: it only sets archived_at, so issues and events stay queryable. Owner/admin only.
  @Delete("/{projectId}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "archive")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> archive(@PathVariable long orgId, @PathVariable long projectId) {
    scopeGuard.require(PatScope.PROJECTS_WRITE);
    if (!useCase.archive(actor.userId(), orgId, projectId)) {
      throw AccessException.notFound(projectId);
    }
    return HttpResponse.noContent();
  }

  private Project requireProject(long orgId, long projectId) {
    return useCase.get(orgId, projectId).orElseThrow(() -> AccessException.notFound(projectId));
  }

  // Null or blank means no provider (the caller is clearing); any other unknown value is a 400.
  private static @Nullable GitProvider parseProvider(@Nullable String raw) {
    if (raw == null || raw.isBlank()) return null;
    return GitProvider.fromDbValue(raw.trim())
        .orElseThrow(
            () ->
                new InvalidProjectException(
                    "gitProvider must be one of: github, gitlab — got: " + raw));
  }
}

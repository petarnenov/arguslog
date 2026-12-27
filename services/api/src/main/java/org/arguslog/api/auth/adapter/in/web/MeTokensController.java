package org.arguslog.api.auth.adapter.in.web;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.arguslog.api.auth.PatScopeGuard;
import org.arguslog.api.auth.adapter.in.web.dto.PatRequest;
import org.arguslog.api.auth.adapter.in.web.dto.PatResponse;
import org.arguslog.api.auth.application.PatUseCase;
import org.arguslog.api.auth.application.PatUseCase.InvalidPatException;
import org.arguslog.api.auth.application.PatUseCase.Issued;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.security.domain.PatScope;
import org.jspecify.annotations.Nullable;

// "My tokens": every endpoint scopes to the authenticated user. Tokens are personal credentials, so
// organization membership never enters the picture. Creating and revoking are dashboard-only: a
// leaked token must not be able to mint a peer token or revoke one.
@Controller("/api/v1/me/tokens")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "me-tokens-controller")
class MeTokensController {

  private final PatUseCase useCase;
  private final PatScopeGuard scopeGuard;
  private final CurrentActor actor;

  MeTokensController(PatUseCase useCase, PatScopeGuard scopeGuard, CurrentActor actor) {
    this.useCase = useCase;
    this.scopeGuard = scopeGuard;
    this.actor = actor;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_9")
  @ApiResponse(responseCode = "200", description = "OK")
  List<PatResponse> list() {
    return useCase.list(actor.userId()).stream().map(PatResponse::from).toList();
  }

  // The answer is 201; the published document has always declared 200.
  @Post
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "create_9")
  @ApiResponse(
      responseCode = "200",
      description = "OK",
      content = @Content(schema = @Schema(implementation = PatResponse.class)))
  MutableHttpResponse<PatResponse> create(@Body PatRequest body) {
    scopeGuard.requireDashboardSession();
    Issued issued =
        useCase.create(actor.userId(), body.name(), body.expiresAt(), parseScopes(body.scopes()));
    return HttpResponse.<PatResponse>status(HttpStatus.CREATED)
        .header(HttpHeaders.LOCATION, String.valueOf(issued.token().id()))
        .body(PatResponse.fromIssued(issued.token(), issued.plaintext()));
  }

  // null wire input → null domain set ("implicit-all", back-compat with pre-V12 callers). An
  // explicit list pins the token to those scopes; unknown wire strings are refused here so a typo
  // can't silently mint an over-scoped token.
  private static @Nullable Set<PatScope> parseScopes(@Nullable List<String> wire) {
    if (wire == null) return null;
    Set<PatScope> out = new LinkedHashSet<>();
    for (String w : wire) {
      try {
        out.add(PatScope.fromWire(w));
      } catch (IllegalArgumentException e) {
        throw new InvalidPatException("Unknown scope: " + w);
      }
    }
    return out;
  }

  @Delete("/{id}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "delete_7")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> delete(@PathVariable long id) {
    scopeGuard.requireDashboardSession();
    if (!useCase.revoke(actor.userId(), id)) {
      return HttpResponse.notFound();
    }
    return HttpResponse.noContent();
  }
}

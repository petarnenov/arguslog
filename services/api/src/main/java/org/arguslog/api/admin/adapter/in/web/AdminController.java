package org.arguslog.api.admin.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Error;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.arguslog.api.admin.PlatformAdminGuard;
import org.arguslog.api.admin.adapter.in.web.dto.AdminAuditResponse;
import org.arguslog.api.admin.adapter.in.web.dto.AdminOrgResponse;
import org.arguslog.api.admin.adapter.in.web.dto.AdminPageResponse;
import org.arguslog.api.admin.adapter.in.web.dto.AdminStatsResponse;
import org.arguslog.api.admin.adapter.in.web.dto.AdminUserResponse;
import org.arguslog.api.admin.adapter.in.web.dto.GrantBonusRequest;
import org.arguslog.api.admin.application.AdminGrantService;
import org.arguslog.api.admin.application.port.AdminQueryPort;
import org.arguslog.api.problem.ProblemResponses;
import org.arguslog.api.security.application.port.CurrentActor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Platform-administrator endpoints. Every method runs PlatformAdminGuard.requireAdmin() first; only
// an interactive (JWT) login from an email in arguslog.platform-admins gets past. State-changing
// methods (POST grant, DELETE revoke) write an entry to admin_audit_log via AdminGrantService.
@Controller("/api/v1/admin")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "admin-controller")
class AdminController {

  private static final Logger log = LoggerFactory.getLogger(AdminController.class);

  private static final int DEFAULT_LIMIT = 25;
  private static final int MAX_LIMIT = 200;

  private final PlatformAdminGuard guard;
  private final AdminQueryPort port;
  private final AdminGrantService grants;
  private final CurrentActor actor;

  AdminController(
      PlatformAdminGuard guard, AdminQueryPort port, AdminGrantService grants, CurrentActor actor) {
    this.guard = guard;
    this.port = port;
    this.grants = grants;
    this.actor = actor;
  }

  @Get("/stats")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "stats")
  @ApiResponse(responseCode = "200", description = "OK")
  AdminStatsResponse stats() {
    guard.requireAdmin();
    return AdminStatsResponse.from(port.stats());
  }

  @Get("/users")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "users")
  @ApiResponse(responseCode = "200", description = "OK")
  AdminPageResponse<AdminUserResponse> users(
      @QueryValue @Nullable String q,
      @QueryValue @Nullable Integer offset,
      @QueryValue @Nullable Integer limit) {
    guard.requireAdmin();
    int off = clampOffset(offset);
    int lim = clampLimit(limit);
    return new AdminPageResponse<>(
        port.listUsers(q, off, lim).stream().map(AdminUserResponse::from).toList(),
        port.countUsers(q),
        off,
        lim);
  }

  @Get("/orgs")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "orgs")
  @ApiResponse(responseCode = "200", description = "OK")
  AdminPageResponse<AdminOrgResponse> orgs(
      @QueryValue @Nullable String q,
      @QueryValue @Nullable Integer offset,
      @QueryValue @Nullable Integer limit) {
    guard.requireAdmin();
    int off = clampOffset(offset);
    int lim = clampLimit(limit);
    return new AdminPageResponse<>(
        port.listOrgs(q, off, lim).stream().map(AdminOrgResponse::from).toList(),
        port.countOrgs(q),
        off,
        lim);
  }

  @Get("/orgs/{orgId}")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "org")
  @ApiResponse(responseCode = "200", description = "OK")
  AdminOrgResponse org(@PathVariable long orgId) {
    guard.requireAdmin();
    return port.getOrg(orgId)
        .map(AdminOrgResponse::from)
        .orElseThrow(() -> new OrgNotFoundException("Organization " + orgId + " not found."));
  }

  // Per-user tier grant. The granted tier covers every org the user owns (per-user billing model).
  // months = 0 is a permanent grant; positive values write a tier_expires_at which the worker
  // downgrades to regular on lapse.
  @Post("/users/{userId}/grant")
  @Consumes(MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "grantUser")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> grantUser(@PathVariable UUID userId, @Body GrantBonusRequest body) {
    String adminEmail = guard.requireAdmin();
    grants.grantToUser(
        userId, body.tier(), body.months(), body.reason(), actor.userId(), adminEmail);
    return HttpResponse.noContent();
  }

  @Delete("/users/{userId}/grant")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "revokeUser")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<Void> revokeUser(@PathVariable UUID userId) {
    String adminEmail = guard.requireAdmin();
    grants.revokeUser(userId, actor.userId(), adminEmail);
    return HttpResponse.noContent();
  }

  @Get("/audit")
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "audit")
  @ApiResponse(responseCode = "200", description = "OK")
  AdminPageResponse<AdminAuditResponse> audit(
      @QueryValue @Nullable Integer offset, @QueryValue @Nullable Integer limit) {
    guard.requireAdmin();
    int off = clampOffset(offset);
    int lim = clampLimit(limit);
    return new AdminPageResponse<>(
        port.listAudit(off, lim).stream().map(AdminAuditResponse::from).toList(),
        port.countAudit(),
        off,
        lim);
  }

  // Local to this controller: an application-wide handler would also claim the
  // IllegalArgumentException of every other endpoint.
  @Error(exception = IllegalArgumentException.class)
  HttpResponse<?> invalidRequest(HttpRequest<?> request, IllegalArgumentException e) {
    log.warn("Admin request rejected: {}", singleLine(e.getMessage()));
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_REQUEST,
        "admin-invalid",
        "Invalid admin request",
        "The admin request is invalid.");
  }

  // The message quotes caller input, which must not be able to forge log lines.
  private static String singleLine(@Nullable String text) {
    return String.valueOf(text).replaceAll("[\\r\\n]+", " ");
  }

  private static int clampOffset(@Nullable Integer offset) {
    if (offset == null || offset < 0) return 0;
    return offset;
  }

  private static int clampLimit(@Nullable Integer limit) {
    if (limit == null || limit <= 0) return DEFAULT_LIMIT;
    return Math.min(limit, MAX_LIMIT);
  }

  static final class OrgNotFoundException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    OrgNotFoundException(String message) {
      super(message);
    }
  }
}

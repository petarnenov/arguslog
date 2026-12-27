package org.arguslog.api.auth.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.UUID;
import org.arguslog.api.admin.PlatformAdminGuard;
import org.arguslog.api.security.application.port.Actor;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.tier.application.port.TierLookupRepository;
import org.arguslog.api.tier.application.port.TierLookupRepository.TierGrantSnapshot;
import org.arguslog.billing.PlanTier;
import org.jspecify.annotations.Nullable;

// GET /api/v1/me — the "who am I" payload the dashboard fetches once on load: the platform-admin
// flag, so the frontend can show the Admin navigation without first calling admin endpoints, plus
// the user's tier and the optional admin grant.
@Controller("/api/v1/me")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "me-controller")
class MeController {

  private final PlatformAdminGuard adminGuard;
  private final TierLookupRepository tiers;
  private final CurrentActor actor;

  MeController(PlatformAdminGuard adminGuard, TierLookupRepository tiers, CurrentActor actor) {
    this.adminGuard = adminGuard;
    this.tiers = tiers;
    this.actor = actor;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "me")
  @ApiResponse(responseCode = "200", description = "OK")
  MeResponse me() {
    UUID userId = actor.userId();
    String email = null;
    String name = null;
    if (actor.current().orElse(null) instanceof Actor.DashboardSession session) {
      email = session.email();
      name = session.displayName();
    }
    String tier = tiers.findTierForUser(userId).orElse(PlanTier.REGULAR).dbValue();
    TierGrantSnapshot grant = tiers.findActiveTierGrant(userId).orElse(null);
    return new MeResponse(
        userId,
        email,
        name,
        adminGuard.isCurrentUserAdmin(),
        tier,
        grant == null ? null : grant.expiresAt(),
        grant == null ? null : grant.reason());
  }

  @Schema(name = "MeResponse")
  record MeResponse(
      @JsonProperty("userId") @Nullable UUID userId,
      @JsonProperty("email") @Nullable String email,
      @JsonProperty("displayName") @Nullable String displayName,
      @JsonProperty("isPlatformAdmin") boolean isPlatformAdmin,
      @JsonProperty("tier") @Nullable String tier,
      @JsonProperty("tierExpiresAt") @Nullable Instant tierExpiresAt,
      @JsonProperty("tierReason") @Nullable String tierReason) {}
}

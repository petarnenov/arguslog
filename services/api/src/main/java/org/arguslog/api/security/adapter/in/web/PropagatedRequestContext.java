package org.arguslog.api.security.adapter.in.web;

import io.micronaut.core.propagation.PropagatedContext;
import io.micronaut.core.propagation.PropagatedContextElement;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.utils.SecurityService;
import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Supplier;
import org.arguslog.api.security.application.port.Actor;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.jspecify.annotations.Nullable;

/** Request scope carried by Micronaut's propagated context, which follows executor switches. */
@Singleton
public class PropagatedRequestContext implements CurrentOrganization, CurrentActor {

  private record OrganizationScope(long orgId) implements PropagatedContextElement {}

  private final SecurityService security;

  public PropagatedRequestContext(SecurityService security) {
    this.security = security;
  }

  /** What a request filter adds to its context to scope the rest of the request. */
  public static PropagatedContextElement organization(long orgId) {
    return new OrganizationScope(orgId);
  }

  @Override
  public OptionalLong id() {
    Optional<OrganizationScope> scope =
        PropagatedContext.getOrEmpty().find(OrganizationScope.class);
    return scope.isPresent() ? OptionalLong.of(scope.get().orgId()) : OptionalLong.empty();
  }

  @Override
  public <T> T runAs(long orgId, Supplier<T> work) {
    return PropagatedContext.getOrEmpty().plus(organization(orgId)).propagate(work);
  }

  @Override
  public Optional<Actor> current() {
    return security.getAuthentication().map(PropagatedRequestContext::actorOf);
  }

  private static Actor actorOf(Authentication authentication) {
    if (authentication instanceof AccessTokenAuthentication token) {
      return new Actor.AccessToken(token.userId(), token.scopes());
    }
    return new Actor.DashboardSession(
        subjectOf(authentication),
        claim(authentication, "email"),
        claim(authentication, "name"),
        claim(authentication, "preferred_username"));
  }

  private static UUID subjectOf(Authentication authentication) {
    try {
      return UUID.fromString(authentication.getName());
    } catch (IllegalArgumentException e) {
      throw new IllegalStateException(
          "JWT subject is not a UUID — Keycloak realm misconfigured?", e);
    }
  }

  private static @Nullable String claim(Authentication authentication, String claim) {
    Object value = authentication.getAttributes().get(claim);
    return value == null ? null : value.toString();
  }
}

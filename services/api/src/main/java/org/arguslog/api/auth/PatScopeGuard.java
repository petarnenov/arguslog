package org.arguslog.api.auth;

import jakarta.inject.Singleton;
import org.arguslog.api.security.application.port.Actor;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.security.domain.PatScope;

/**
 * Inline scope check for endpoints that mutate something a PAT-only client should be allowed to do
 * explicitly (releases:write, sourcemaps:write, …).
 *
 * <p>Dashboard sessions are the implicit owner and pass without a scope check. A token must carry
 * the required scope or have no scopes at all (the implicit-all contract for tokens minted before
 * scopes existed).
 */
@Singleton
public class PatScopeGuard {

  private final CurrentActor actor;

  public PatScopeGuard(CurrentActor actor) {
    this.actor = actor;
  }

  public void require(PatScope required) {
    if (actor.current().orElse(null) instanceof Actor.AccessToken token
        && !token.scopes().contains(required)) {
      throw new MissingPatScopeException("PAT missing required scope: " + required.wire());
    }
  }

  /**
   * Block PAT-driven calls entirely. Used for sensitive operations where letting a PAT escalate
   * (e.g. minting another PAT) would be a privilege-escalation vector even with a scope check.
   */
  public void requireDashboardSession() {
    if (actor.current().orElse(null) instanceof Actor.AccessToken) {
      throw new MissingPatScopeException(
          "This endpoint is only available to dashboard sessions, not PATs.");
    }
  }
}

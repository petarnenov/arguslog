package org.arguslog.api.adapter.in.web.access;

import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.web.router.Router;
import org.arguslog.api.application.port.UserRepository;
import org.arguslog.api.security.adapter.in.web.RequestFilterOrder;
import org.arguslog.api.security.adapter.in.web.RouteResolution;
import org.arguslog.api.security.application.port.Actor;
import org.arguslog.api.security.application.port.CurrentActor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Realigns the {@code users} row to the JWT subject on every authenticated request, before the
 * guards inspect membership. Two failure modes this prevents:
 *
 * <ol>
 *   <li>Invited user signs in for the first time. The invitation pre-created a placeholder row
 *       keyed by email with a random UUID; without this filter, the JWT {@code sub} never binds to
 *       that row, so the membership stays orphaned and the user appears stuck on "(invitation
 *       pending)".
 *   <li>Keycloak realm reseed rotates the user's {@code sub}. The email-keyed fallback of {@link
 *       UserRepository#upsertFromJwt} carries memberships across via the V6 {@code ON UPDATE
 *       CASCADE}.
 * </ol>
 *
 * <p>Personal access tokens cannot be issued without an existing user row, so there is nothing to
 * sync for them.
 */
@ServerFilter("/api/v1/**")
class UserSyncFilter implements Ordered {

  private static final Logger log = LoggerFactory.getLogger(UserSyncFilter.class);

  private final UserRepository users;
  private final CurrentActor actor;
  private final Router router;

  UserSyncFilter(UserRepository users, CurrentActor actor, Router router) {
    this.users = users;
    this.actor = actor;
    this.router = router;
  }

  @RequestFilter
  @ExecuteOn(TaskExecutors.BLOCKING)
  void sync(HttpRequest<?> request) {
    if (RouteResolution.of(router, request) == RouteResolution.REFUSED) {
      return;
    }
    if (actor.current().orElse(null) instanceof Actor.DashboardSession session) {
      upsert(session);
    }
  }

  @Override
  public int getOrder() {
    return RequestFilterOrder.USER_SYNC;
  }

  private void upsert(Actor.DashboardSession session) {
    String email = session.email();
    if (email == null || email.isBlank()) {
      // Realm without an email claim — nothing to bind to. Don't fail the request; the guards
      // still get to deny it on membership grounds.
      return;
    }
    try {
      users.upsertFromJwt(session.userId(), email, displayNameOf(session, email));
    } catch (RuntimeException e) {
      // Never block a request because of a sync hiccup (e.g., a transient DB error). The membership
      // check that runs next will surface the real authorization outcome.
      log.warn("upsertFromJwt failed for sub={} email={}", session.userId(), email, e);
    }
  }

  private static String displayNameOf(Actor.DashboardSession session, String email) {
    String displayName = session.displayName();
    if (displayName != null && !displayName.isBlank()) {
      return displayName;
    }
    // GH #39 — magic-link sign-in tokens can carry only `email`. Writing NULL is forbidden: the
    // Members UI keys "(invitation pending)" off display_name == NULL.
    int at = email.indexOf('@');
    return at > 0 ? email.substring(0, at) : email;
  }
}

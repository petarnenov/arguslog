package org.arguslog.api.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.arguslog.api.auth.domain.PersonalAccessToken;
import org.arguslog.api.security.application.port.Actor;
import org.arguslog.api.security.domain.PatScope;
import org.junit.jupiter.api.Test;

class PatScopeGuardTest {

  private static final UUID USER = UUID.randomUUID();

  @Test
  void noAuthenticationIsTreatedAsJwtSession() {
    PatScopeGuard guard = new PatScopeGuard(Optional::empty);

    assertThatCode(() -> guard.require(PatScope.RELEASES_WRITE)).doesNotThrowAnyException();
    assertThatCode(guard::requireDashboardSession).doesNotThrowAnyException();
  }

  @Test
  void jwtAuthenticationBypassesScopeCheck() {
    PatScopeGuard guard = guardFor(new Actor.DashboardSession(USER, "a@example.test", "A", null));

    assertThatCode(() -> guard.require(PatScope.RELEASES_WRITE)).doesNotThrowAnyException();
    assertThatCode(guard::requireDashboardSession).doesNotThrowAnyException();
  }

  @Test
  void patWithRequiredScopePasses() {
    PatScopeGuard guard = tokenWith(Set.of(PatScope.RELEASES_WRITE));

    assertThatCode(() -> guard.require(PatScope.RELEASES_WRITE)).doesNotThrowAnyException();
  }

  @Test
  void patWithoutRequiredScopeIsDenied() {
    PatScopeGuard guard = tokenWith(Set.of(PatScope.SOURCEMAPS_WRITE));

    assertThatThrownBy(() -> guard.require(PatScope.RELEASES_WRITE))
        .isInstanceOf(MissingPatScopeException.class)
        .hasMessageContaining("releases:write");
  }

  @Test
  void patWithNullScopesIsImplicitAll() {
    PersonalAccessToken legacy =
        new PersonalAccessToken(1, USER, "old", "test", null, null, Instant.now(), null);
    PatScopeGuard guard = tokenWith(legacy.effectiveScopes());

    assertThatCode(() -> guard.require(PatScope.RELEASES_WRITE)).doesNotThrowAnyException();
  }

  @Test
  void anyPatIsRefusedWhereADashboardSessionIsRequired() {
    PatScopeGuard guard = tokenWith(PatScope.all());

    assertThatThrownBy(guard::requireDashboardSession).isInstanceOf(MissingPatScopeException.class);
  }

  private static PatScopeGuard tokenWith(Set<PatScope> scopes) {
    return guardFor(new Actor.AccessToken(USER, scopes));
  }

  private static PatScopeGuard guardFor(Actor actor) {
    return new PatScopeGuard(() -> Optional.of(actor));
  }
}

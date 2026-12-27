package org.arguslog.api.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.admin.config.PlatformAdminProperties;
import org.arguslog.api.security.application.port.Actor;
import org.arguslog.api.security.domain.PatScope;
import org.junit.jupiter.api.Test;

class PlatformAdminGuardTest {

  private static final String ADMIN = "admin@example.test";

  @Test
  void requireAdminPassesWhenJwtEmailMatchesAllowlist() {
    assertThat(guard(List.of(ADMIN), session(ADMIN)).requireAdmin()).isEqualTo(ADMIN);
  }

  @Test
  void requireAdminLowercasesIncomingEmail() {
    assertThat(guard(List.of(ADMIN), session(" Admin@Example.TEST ")).requireAdmin())
        .isEqualTo(ADMIN);
  }

  @Test
  void requireAdminThrowsWhenEmailNotInList() {
    PlatformAdminGuard guard = guard(List.of(ADMIN), session("other@example.test"));

    assertThatThrownBy(guard::requireAdmin)
        .isInstanceOf(PlatformAdminGuard.AdminAccessDeniedException.class);
  }

  @Test
  void requireAdminRejectsNonJwtAuthentication() {
    PlatformAdminGuard guard =
        guard(List.of(ADMIN), new Actor.AccessToken(UUID.randomUUID(), PatScope.all()));

    assertThatThrownBy(guard::requireAdmin)
        .isInstanceOf(PlatformAdminGuard.AdminAccessDeniedException.class)
        .hasMessageContaining("interactive login");
    assertThat(guard.isCurrentUserAdmin()).isFalse();
  }

  @Test
  void requireAdminRejectsEmptyAllowlist() {
    assertThatThrownBy(guard(List.of(), session(ADMIN))::requireAdmin)
        .isInstanceOf(PlatformAdminGuard.AdminAccessDeniedException.class);
  }

  @Test
  void aSessionWithoutAnEmailIsNeverAdmin() {
    for (String email : new String[] {null, " "}) {
      assertThatThrownBy(guard(List.of(ADMIN), session(email))::requireAdmin)
          .isInstanceOf(PlatformAdminGuard.AdminAccessDeniedException.class);
    }
  }

  @Test
  void isCurrentUserAdminReturnsBooleanWithoutThrowing() {
    assertThat(guard(List.of(ADMIN), session(ADMIN)).isCurrentUserAdmin()).isTrue();
    assertThat(guard(List.of(ADMIN), session("x@example.test")).isCurrentUserAdmin()).isFalse();
    assertThat(
            new PlatformAdminGuard(new PlatformAdminProperties(List.of(ADMIN)), Optional::empty)
                .isCurrentUserAdmin())
        .isFalse();
  }

  private static Actor session(String email) {
    return new Actor.DashboardSession(UUID.randomUUID(), email, null, null);
  }

  private static PlatformAdminGuard guard(List<String> admins, Actor actor) {
    return new PlatformAdminGuard(new PlatformAdminProperties(admins), () -> Optional.of(actor));
  }
}

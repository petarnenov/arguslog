package org.arguslog.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.micronaut.security.utils.SecurityService;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.arguslog.api.security.adapter.in.web.PropagatedRequestContext;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.junit.jupiter.api.Test;

class CurrentOrganizationScopeTest {

  private final CurrentOrganization organization =
      new PropagatedRequestContext(mock(SecurityService.class));

  @Test
  void nestedRunAsRestoresTheOuterOrganization() {
    String seen =
        organization.runAs(
            1,
            () -> {
              long inner = organization.runAs(2, organization::require);
              return inner + "," + organization.require();
            });

    assertThat(seen).isEqualTo("2,1");
    assertThat(organization.id()).isEmpty();
  }

  @Test
  void failedWorkLeavesNoOrganizationBehind() {
    assertThatThrownBy(
            () ->
                organization.runAs(
                    1,
                    () -> {
                      throw new UnsupportedOperationException("boom");
                    }))
        .isInstanceOf(UnsupportedOperationException.class);

    assertThat(organization.id()).isEmpty();
  }

  @Test
  void requireOutsideAnyScopeFails() {
    assertThatThrownBy(organization::require).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void anUnrelatedThreadDoesNotSeeTheOrganization() {
    try (var executor = Executors.newSingleThreadExecutor()) {
      OptionalLong elsewhere =
          organization.runAs(
              1, () -> CompletableFuture.supplyAsync(organization::id, executor).join());

      assertThat(elsewhere).isEmpty();
    }
  }
}

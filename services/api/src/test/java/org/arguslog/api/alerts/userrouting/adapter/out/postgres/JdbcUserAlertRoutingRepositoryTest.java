package org.arguslog.api.alerts.userrouting.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micronaut.context.ApplicationContext;
import java.util.UUID;
import org.arguslog.api.alerts.userrouting.application.port.UserAlertRoutingRepository;
import org.arguslog.api.alerts.userrouting.application.port.UserAlertRoutingRepository.DuplicateRowException;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcUserAlertRoutingRepositoryTest {

  private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000002");

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static long organizationId;
  private static UserAlertRoutingRepository repository;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    PostgresSupport.execute(
        POSTGRES,
        "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme'), (2, 'b', 'B')",
        "INSERT INTO projects (id, org_id, slug, name, platform)"
            + " VALUES (101, 1, 'web', 'Web', 'javascript')",
        "INSERT INTO users (id, email) VALUES ('"
            + ALICE
            + "', 'alice@example.com'), ('"
            + BOB
            + "', 'bob@example.com')",
        "INSERT INTO alert_destinations (id, org_id, kind, name, config_encrypted)"
            + " VALUES (11, 1, 'webhook', 'dm', '\\x01'), (12, 1, 'webhook', 'team', '\\x01')");
    context = PostgresSupport.context(POSTGRES);
    repository =
        PostgresSupport.inOrganization(
            context,
            UserAlertRoutingRepository.class,
            context.getBean(JdbcUserAlertRoutingRepository.class),
            () -> organizationId);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @BeforeEach
  void clean() throws Exception {
    organizationId = 1L;
    PostgresSupport.execute(POSTGRES, "TRUNCATE user_alert_routing_overrides");
  }

  @Test
  void listsOwnOverridesNewestFirstAndFindsThemByOwner() throws Exception {
    UserAlertRoutingOverride orgWide = repository.upsert(1L, ALICE, null, 11L, Mode.ADDITIVE);
    Thread.sleep(5);
    UserAlertRoutingOverride scoped = repository.upsert(1L, ALICE, 101L, 11L, Mode.REPLACE);
    repository.upsert(1L, BOB, null, 11L, Mode.ADDITIVE);

    assertThat(orgWide.projectId()).isNull();
    assertThat(scoped.projectId()).isEqualTo(101L);
    assertThat(scoped.mode()).isEqualTo(Mode.REPLACE);
    assertThat(repository.listForUser(1L, ALICE)).containsExactly(scoped, orgWide);
    assertThat(repository.find(1L, ALICE, orgWide.id())).contains(orgWide);
    assertThat(repository.find(1L, BOB, orgWide.id())).isEmpty();
  }

  @Test
  void upsertingTheSameScopeAgainChangesOnlyTheMode() {
    UserAlertRoutingOverride first = repository.upsert(1L, ALICE, null, 11L, Mode.ADDITIVE);

    UserAlertRoutingOverride second = repository.upsert(1L, ALICE, null, 11L, Mode.REPLACE);

    assertThat(second.id()).isEqualTo(first.id());
    assertThat(second.createdAt()).isEqualTo(first.createdAt());
    assertThat(second.mode()).isEqualTo(Mode.REPLACE);
    assertThat(repository.listForUser(1L, ALICE)).containsExactly(second);
  }

  @Test
  void updateRewritesTheRowOfItsOwnerOnly() {
    UserAlertRoutingOverride row = repository.upsert(1L, ALICE, null, 11L, Mode.ADDITIVE);

    assertThat(repository.update(1L, BOB, row.id(), 101L, 12L, Mode.REPLACE)).isEmpty();
    assertThat(repository.update(1L, ALICE, row.id(), 101L, 12L, Mode.REPLACE))
        .hasValueSatisfying(
            updated -> {
              assertThat(updated.projectId()).isEqualTo(101L);
              assertThat(updated.destinationId()).isEqualTo(12L);
              assertThat(updated.mode()).isEqualTo(Mode.REPLACE);
            });
    assertThat(repository.update(1L, ALICE, row.id(), null, 12L, Mode.ADDITIVE))
        .hasValueSatisfying(updated -> assertThat(updated.projectId()).isNull());
  }

  @Test
  void updatingOntoAnotherRowsScopeIsADuplicateAndChangesNothing() {
    repository.upsert(1L, ALICE, null, 11L, Mode.ADDITIVE);
    UserAlertRoutingOverride other = repository.upsert(1L, ALICE, null, 12L, Mode.ADDITIVE);

    assertThatThrownBy(() -> repository.update(1L, ALICE, other.id(), null, 11L, Mode.REPLACE))
        .isInstanceOf(DuplicateRowException.class)
        .hasMessage("you already have a routing override for that scope and destination");
    assertThat(repository.find(1L, ALICE, other.id())).contains(other);
  }

  @Test
  void deleteIsScopedToTheOwner() {
    UserAlertRoutingOverride row = repository.upsert(1L, ALICE, null, 11L, Mode.ADDITIVE);

    assertThat(repository.delete(1L, BOB, row.id())).isFalse();
    assertThat(repository.delete(1L, ALICE, row.id())).isTrue();
    assertThat(repository.delete(1L, ALICE, row.id())).isFalse();
    assertThat(repository.listForUser(1L, ALICE)).isEmpty();
  }

  @Test
  void anotherOrganizationSeesAndChangesNothing() {
    UserAlertRoutingOverride row = repository.upsert(1L, ALICE, null, 11L, Mode.ADDITIVE);

    assertThat(repository.listForUser(2L, ALICE)).isEmpty();
    assertThat(repository.find(2L, ALICE, row.id())).isEmpty();
    assertThat(repository.update(2L, ALICE, row.id(), null, 11L, Mode.REPLACE)).isEmpty();
    assertThat(repository.delete(2L, ALICE, row.id())).isFalse();
  }
}

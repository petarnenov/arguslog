package org.arguslog.api.releases.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.releases.application.port.DuplicateReleaseException;
import org.arguslog.api.releases.application.port.ReleaseRepository;
import org.arguslog.api.releases.domain.Release;
import org.arguslog.api.releases.domain.ReleaseInput;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcReleaseRepositoryTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static long organizationId;
  private static ReleaseRepository repository;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    seed();
    context = PostgresSupport.context(POSTGRES);
    repository =
        PostgresSupport.inOrganization(
            context,
            ReleaseRepository.class,
            context.getBean(JdbcReleaseRepository.class),
            () -> organizationId);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @BeforeEach
  void prime() throws Exception {
    organizationId = 1L;
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "TRUNCATE releases RESTART IDENTITY CASCADE");
    }
  }

  @Test
  void createReturnsPersistedRowWithGeneratedFields() {
    Release out = repository.create(101L, ReleaseInput.versionOnly("1.0.0"));
    assertThat(out.id()).isPositive();
    assertThat(out.projectId()).isEqualTo(101L);
    assertThat(out.version()).isEqualTo("1.0.0");
    assertThat(out.createdAt()).isNotNull();
  }

  @Test
  void duplicateProjectVersionTriggersDuplicateKey() {
    repository.create(101L, ReleaseInput.versionOnly("1.0.0"));
    assertThatThrownBy(() -> repository.create(101L, ReleaseInput.versionOnly("1.0.0")))
        .isInstanceOf(DuplicateReleaseException.class);
  }

  @Test
  void sameVersionAcrossDifferentProjectsIsAllowed() {
    repository.create(101L, ReleaseInput.versionOnly("1.0.0"));
    organizationId = 2L; // org 2 owns project 102
    Release other = repository.create(102L, ReleaseInput.versionOnly("1.0.0"));
    assertThat(other.projectId()).isEqualTo(102L);
  }

  @Test
  void listOrdersByCreatedDescThenIdDesc() throws Exception {
    Release first = repository.create(101L, ReleaseInput.versionOnly("1.0.0"));
    Thread.sleep(5);
    Release second = repository.create(101L, ReleaseInput.versionOnly("1.0.1"));

    List<Release> page = repository.listForProject(101L);
    assertThat(page).extracting(Release::id).containsExactly(second.id(), first.id());
  }

  @Test
  void findByIdRespectsProjectScope() {
    Release inProject101 = repository.create(101L, ReleaseInput.versionOnly("1.0.0"));

    assertThat(repository.find(101L, inProject101.id())).isPresent();
    // Wrong project id (even within the same org) returns empty.
    assertThat(repository.find(102L, inProject101.id())).isEmpty();
  }

  @Test
  void findByVersionReturnsTheRow() {
    Release created = repository.create(101L, ReleaseInput.versionOnly("v2.0.0-rc1"));
    assertThat(repository.findByVersion(101L, "v2.0.0-rc1")).contains(created);
    assertThat(repository.findByVersion(101L, "missing")).isEmpty();
  }

  @Test
  void metadataFieldsSurviveRoundtrip() {
    Instant released = Instant.parse("2026-05-14T10:30:00Z");
    Release created =
        repository.create(
            101L,
            new ReleaseInput(
                "1.5.0",
                released,
                "abc1234567890",
                "main",
                "production",
                "## Notes\n- shipped widget\n"));

    Release fetched = repository.find(101L, created.id()).orElseThrow();
    assertThat(fetched.releasedAt()).isEqualTo(released);
    assertThat(fetched.gitSha()).isEqualTo("abc1234567890");
    assertThat(fetched.gitRef()).isEqualTo("main");
    assertThat(fetched.deployStage()).isEqualTo("production");
    assertThat(fetched.changelog()).contains("shipped widget");
  }

  @Test
  void updatePersistsNewVersionAndMetadata() {
    Release created = repository.create(101L, ReleaseInput.versionOnly("upd-1.0.0"));
    Optional<Release> updated =
        repository.update(
            101L,
            created.id(),
            new ReleaseInput(
                "upd-1.0.1",
                Instant.parse("2026-05-14T11:00:00Z"),
                "def4567",
                "release/v1",
                "staging",
                null));

    assertThat(updated).isPresent();
    assertThat(updated.get().version()).isEqualTo("upd-1.0.1");
    assertThat(updated.get().gitSha()).isEqualTo("def4567");
    assertThat(updated.get().deployStage()).isEqualTo("staging");
    assertThat(updated.get().changelog()).isNull();
  }

  @Test
  void updateOnMissingReleaseReturnsEmpty() {
    Optional<Release> missing = repository.update(101L, 9999L, ReleaseInput.versionOnly("nope"));
    assertThat(missing).isEmpty();
  }

  @Test
  void deleteRemovesTheRow() {
    Release created = repository.create(101L, ReleaseInput.versionOnly("del-1.0.0"));
    assertThat(repository.delete(101L, created.id())).isTrue();
    assertThat(repository.find(101L, created.id())).isEmpty();
    // Second delete is a no-op.
    assertThat(repository.delete(101L, created.id())).isFalse();
  }

  // RLS-isolation cannot be exercised here: Testcontainers logs in as the table owner, who
  // bypasses RLS by default. Prod uses a non-owner role so the policy fires there. Adding
  // FORCE ROW LEVEL SECURITY just for tests would diverge from the rest of the schema and
  // hide a real owner-bypass risk. Tracked: tests/integration owner-vs-app-role split (P4).

  @Test
  void renamingOntoAnExistingVersionIsADuplicateAndLeavesTheRowUnchanged() {
    repository.create(101L, ReleaseInput.versionOnly("1.0.0"));
    Release other = repository.create(101L, ReleaseInput.versionOnly("2.0.0"));

    assertThatThrownBy(() -> repository.update(101L, other.id(), ReleaseInput.versionOnly("1.0.0")))
        .isInstanceOf(DuplicateReleaseException.class);
    assertThat(repository.find(101L, other.id())).contains(other);
  }

  @Test
  void absentMetadataStaysNull() {
    Release created = repository.create(101L, ReleaseInput.versionOnly("bare"));

    assertThat(created.releasedAt()).isNull();
    assertThat(created.gitSha()).isNull();
    assertThat(created.gitRef()).isNull();
    assertThat(created.deployStage()).isNull();
    assertThat(created.changelog()).isNull();
  }

  // ── helpers ─────────────────────────────────────────────────────────────

  private static void seed() throws Exception {
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (2, 'other', 'Other')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (101, 1, 'web', 'Web', 'javascript')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (102, 2, 'api', 'Api', 'java')");
    }
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}

package org.arguslog.api.slack.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import org.arguslog.api.slack.application.port.SlackWorkspaceRepository;
import org.arguslog.api.slack.application.port.SlackWorkspaceWriteRepository;
import org.arguslog.api.slack.domain.SlackWorkspace;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcSlackWorkspaceRepositoryTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static long organizationId;
  private static SlackWorkspaceRepository reads;
  private static SlackWorkspaceWriteRepository writes;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    seed();
    context = PostgresSupport.context(POSTGRES);
    reads =
        PostgresSupport.inOrganization(
            context,
            SlackWorkspaceRepository.class,
            context.getBean(JdbcSlackWorkspaceRepository.class),
            () -> organizationId);
    writes =
        PostgresSupport.inOrganization(
            context,
            SlackWorkspaceWriteRepository.class,
            context.getBean(JdbcSlackWorkspaceRepository.class),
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
      exec(conn, "TRUNCATE slack_workspaces RESTART IDENTITY CASCADE");
    }
  }

  @Test
  void upsertInsertsThenRoundTripsTheToken() {
    SlackWorkspace row =
        writes.upsert(
            "T123",
            "Acme Workspace",
            "xoxb-fake-token",
            1L,
            101L,
            null,
            "https://hooks.slack.com/services/T/B/secret",
            "#alerts");

    assertThat(row.id()).isPositive();
    assertThat(row.slackTeamId()).isEqualTo("T123");
    assertThat(row.installToken()).isEqualTo("xoxb-fake-token");
    assertThat(row.orgId()).isEqualTo(1L);
    assertThat(row.defaultProjectId()).isEqualTo(101L);
    assertThat(row.deactivatedAt()).isNull();
    // Webhook URL cipher round-trips end-to-end, channel passes through plain.
    assertThat(row.webhookUrl()).isEqualTo("https://hooks.slack.com/services/T/B/secret");
    assertThat(row.webhookChannel()).isEqualTo("#alerts");
    assertThat(row.hasWebhook()).isTrue();
  }

  @Test
  void upsertOnConflictRotatesTheTokenAndReactivates() {
    SlackWorkspace first = writes.upsert("T123", "Acme", "xoxb-old", 1L, null, null, null, null);
    writes.deactivate(first.id());

    SlackWorkspace reinstall =
        writes.upsert("T123", "Acme Renamed", "xoxb-new", 1L, 101L, null, null, null);

    assertThat(reinstall.id()).isEqualTo(first.id());
    assertThat(reinstall.slackTeamName()).isEqualTo("Acme Renamed");
    assertThat(reinstall.installToken()).isEqualTo("xoxb-new");
    assertThat(reinstall.defaultProjectId()).isEqualTo(101L);
    assertThat(reinstall.deactivatedAt()).isNull();
  }

  @Test
  void findActiveByTeamIdMissesDeactivatedRows() {
    SlackWorkspace row = writes.upsert("T123", "Acme", "tok", 1L, null, null, null, null);
    assertThat(reads.findActiveByTeamId("T123")).isPresent();

    writes.deactivate(row.id());
    assertThat(reads.findActiveByTeamId("T123")).isEmpty();
    assertThat(reads.findActiveByTeamId("T999")).isEmpty();
  }

  @Test
  void setDefaultProjectUpdatesTheRow() {
    SlackWorkspace row = writes.upsert("T123", "Acme", "tok", 1L, null, null, null, null);
    assertThat(row.defaultProjectId()).isNull();

    SlackWorkspace updated = writes.setDefaultProject(row.id(), 102L);
    assertThat(updated.defaultProjectId()).isEqualTo(102L);

    // Clearing back to null also supported (use case: project deleted; operator picks another).
    SlackWorkspace cleared = writes.setDefaultProject(row.id(), null);
    assertThat(cleared.defaultProjectId()).isNull();
  }

  @Test
  void listForOrgRespectsRlsAndIncludesDeactivatedRows() {
    SlackWorkspace alive = writes.upsert("T1", "Alive", "tok1", 1L, null, null, null, null);
    SlackWorkspace dead = writes.upsert("T2", "Dead", "tok2", 1L, null, null, null, null);
    writes.deactivate(dead.id());

    List<SlackWorkspace> rows = reads.listForOrg(1L);
    // listForOrg is the dashboard view → returns both alive and revoked rows; UI filters as
    // needed. This mirrors the DSN listAllForProject pattern.
    assertThat(rows).extracting(SlackWorkspace::slackTeamId).containsExactly("T2", "T1");
    assertThat(rows.stream().filter(SlackWorkspace::isActive).count()).isEqualTo(1L);
    assertThat(alive.installToken()).isEqualTo("tok1"); // the cipher round-trips the token
  }

  @Test
  void tokenAndWebhookAreEncryptedAtRestAndAnAbsentWebhookStaysNull() throws Exception {
    writes.upsert("T1", "Hooked", "xoxb-plain", 1L, null, null, "https://hooks.example/x", "#a");
    SlackWorkspace bare = writes.upsert("T2", "Bare", "xoxb-bare", 1L, null, null, null, null);

    assertThat(
            PostgresSupport.value(
                POSTGRES,
                "SELECT count(*) FROM slack_workspaces w WHERE w::text LIKE '%xoxb-%'"
                    + " OR w::text LIKE '%hooks.example%'"))
        .isEqualTo("0");
    assertThat(bare.webhookUrl()).isNull();
    assertThat(bare.webhookChannel()).isNull();
    assertThat(bare.defaultProjectId()).isNull();
    assertThat(bare.installedByUserId()).isNull();
    assertThat(bare.hasWebhook()).isFalse();
  }

  @Test
  void setDefaultProjectOnAnUnknownWorkspaceFails() {
    assertThatThrownBy(() -> writes.setDefaultProject(9999L, 101L))
        .isInstanceOf(IllegalStateException.class);
  }

  // ── helpers ─────────────────────────────────────────────────────────────

  private static void seed() throws Exception {
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (101, 1, 'web', 'Web', 'javascript')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (102, 1, 'api', 'Api', 'java')");
    }
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}

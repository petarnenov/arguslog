package org.arguslog.api.security.rls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micronaut.context.ApplicationContext;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.arguslog.api.adapter.out.postgres.JdbcIssueRepository;
import org.arguslog.api.alerts.adapter.out.postgres.JdbcAlertDestinationRepository;
import org.arguslog.api.alerts.adapter.out.postgres.JdbcAlertRuleRepository;
import org.arguslog.api.alerts.domain.DestinationKind;
import org.arguslog.api.alerts.userrouting.adapter.out.postgres.JdbcUserAlertRoutingRepository;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;
import org.arguslog.api.domain.Issue;
import org.arguslog.api.releases.adapter.out.postgres.JdbcReleaseRepository;
import org.arguslog.api.releases.adapter.out.postgres.JdbcSourceMapArtifactRepository;
import org.arguslog.api.releases.domain.Release;
import org.arguslog.api.releases.domain.ReleaseInput;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.arguslog.api.slack.adapter.out.postgres.JdbcSlackWorkspaceRepository;
import org.arguslog.api.testsupport.PostgresSupport;
import org.arguslog.crypto.SecretCipher;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * Locks the row-level security policies in {@code V1__initial_schema.sql} as a real isolation
 * boundary, not just a soft hint.
 *
 * <p>Why a separate test class: every other Testcontainers test in the api module connects as the
 * Postgres superuser ({@code postgres}), which carries the implicit BYPASSRLS attribute and
 * therefore never triggers the RLS policies — useful for setup, useless for proving the policies
 * actually fire. This test deliberately splits the connections in two:
 *
 * <ol>
 *   <li><b>Owner connection</b> (superuser, bypasses RLS) — runs Flyway, seeds two orgs and one
 *       project per org. Required to plant cross-org data so RLS has something to filter.
 *   <li><b>App connection</b> (non-owner role with NOBYPASSRLS) — exercises every policy as the app
 *       would in production. {@code arguslog.org_id} is set per "request", and the test asserts
 *       that reads return only the requested org's rows and that inserts honor the {@code WITH
 *       CHECK} clauses.
 * </ol>
 *
 * <p>The owner-vs-app split mirrors what a managed Postgres requires anyway — the {@code postgres}
 * role provisions the schema, app connections use a separate role with the minimum needed grants
 * and NOBYPASSRLS.
 */
@Testcontainers
class RowLevelSecurityIsolationTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static HikariDataSource ownerDs;
  private static HikariDataSource appDs;
  private static ApplicationContext app;
  private static CurrentOrganization organization;

  @BeforeAll
  static void boot() throws Exception {
    ownerDs = pool(POSTGRES.getUsername(), POSTGRES.getPassword());

    PostgresSupport.migrate(POSTGRES);

    // Seed two orgs + one project each so the RLS-checked reads have something to filter.
    try (Connection conn = ownerDs.getConnection();
        Statement st = conn.createStatement()) {
      st.execute("INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      st.execute("INSERT INTO organizations (id, slug, name) VALUES (2, 'other', 'Other')");
      st.execute(
          "INSERT INTO projects (id, org_id, slug, name, platform)"
              + " VALUES (101, 1, 'web', 'Web', 'javascript')");
      st.execute(
          "INSERT INTO projects (id, org_id, slug, name, platform)"
              + " VALUES (201, 2, 'api', 'API', 'java')");
    }

    // Create a non-owner role that the app pretends to be. NOBYPASSRLS is the critical bit —
    // any SELECT/INSERT/UPDATE/DELETE this role issues must pass the policies.
    try (Connection conn = ownerDs.getConnection();
        Statement st = conn.createStatement()) {
      st.execute("CREATE ROLE app_role LOGIN PASSWORD 'app_pwd' NOBYPASSRLS NOSUPERUSER");
      st.execute("GRANT USAGE ON SCHEMA public TO app_role");
      st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO app_role");
      st.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO app_role");
    }

    appDs = pool("app_role", "app_pwd");

    // One connection, so every repository call reuses the one the previous organization used.
    app =
        PostgresSupport.context(
            POSTGRES,
            Map.of(
                "datasources.default.username",
                "app_role",
                "datasources.default.password",
                "app_pwd",
                "datasources.default.maximum-pool-size",
                1,
                "datasources.default.minimum-idle",
                0,
                "flyway.datasources.default.enabled",
                false));
    organization = app.getBean(CurrentOrganization.class);
  }

  @AfterAll
  static void stop() {
    if (app != null) app.close();
    if (appDs != null) appDs.close();
    if (ownerDs != null) ownerDs.close();
  }

  // ── reads ───────────────────────────────────────────────────────────────

  @Test
  void appRoleSeesOnlyItsOrgsProjects() throws Exception {
    try (Connection conn = appDs.getConnection()) {
      setOrgContext(conn, 1L);
      List<Long> ids = projectIds(conn);
      assertThat(ids).containsExactly(101L);

      setOrgContext(conn, 2L);
      ids = projectIds(conn);
      assertThat(ids).containsExactly(201L);
    }
  }

  @Test
  void appRoleSeesNoProjectsWhenOrgContextIsUnset() throws Exception {
    // RLS USING(...) returns false when current_setting fails — no rows leak.
    try (Connection conn = appDs.getConnection()) {
      assertThat(projectIds(conn)).isEmpty();
    }
  }

  @Test
  void appRoleSeesNoProjectsWhenOrgContextPointsAtOrgWithNone() throws Exception {
    try (Connection conn = appDs.getConnection()) {
      setOrgContext(conn, 999L); // unknown org
      assertThat(projectIds(conn)).isEmpty();
    }
  }

  // ── writes ──────────────────────────────────────────────────────────────

  @Test
  void appRoleCannotInsertProjectIntoAnotherOrg() throws Exception {
    try (Connection conn = appDs.getConnection()) {
      setOrgContext(conn, 1L);
      try (PreparedStatement ps =
          conn.prepareStatement(
              "INSERT INTO projects (org_id, slug, name, platform)"
                  + " VALUES (?, 'evil', 'Evil', 'go')")) {
        ps.setLong(1, 2L); // pretending to be org 1, writing into org 2
        assertThatThrownBy(ps::execute)
            .isInstanceOf(SQLException.class)
            .hasMessageContaining("row-level security");
      }
    }
  }

  @Test
  void appRoleCanInsertProjectIntoItsOwnOrg() throws Exception {
    try (Connection conn = appDs.getConnection()) {
      setOrgContext(conn, 1L);
      try (PreparedStatement ps =
          conn.prepareStatement(
              "INSERT INTO projects (org_id, slug, name, platform)"
                  + " VALUES (?, 'mobile', 'Mobile', 'react-native') RETURNING id")) {
        ps.setLong(1, 1L);
        try (ResultSet rs = ps.executeQuery()) {
          rs.next();
          assertThat(rs.getLong(1)).isPositive();
        }
      }
    }
  }

  // ── repositories on a reused connection ─────────────────────────────────

  @Test
  void releaseAndSourceMapRepositoriesNeverCrossOrganizations() {
    JdbcReleaseRepository releases = app.getBean(JdbcReleaseRepository.class);
    JdbcSourceMapArtifactRepository artifacts = app.getBean(JdbcSourceMapArtifactRepository.class);
    Release theirs =
        organization.runAs(2L, () -> releases.create(201L, ReleaseInput.versionOnly("b-1")));
    long theirArtifact =
        organization
            .runAs(2L, () -> artifacts.upsert(theirs.id(), "k", "dist/b.js", "b".repeat(64), 1L))
            .id();

    organization.runAs(
        1L,
        () -> {
          assertThat(releases.listForProject(201L)).isEmpty();
          assertThat(releases.find(201L, theirs.id())).isEmpty();
          assertThat(releases.findByVersion(201L, "b-1")).isEmpty();
          assertThat(releases.update(201L, theirs.id(), ReleaseInput.versionOnly("x"))).isEmpty();
          assertThat(releases.delete(201L, theirs.id())).isFalse();
          assertThat(artifacts.listForRelease(theirs.id())).isEmpty();
          assertThat(artifacts.findUnderRelease(theirs.id(), theirArtifact)).isEmpty();
          assertThat(artifacts.delete(theirs.id(), theirArtifact)).isFalse();
          return null;
        });

    organization.runAs(
        2L,
        () -> {
          assertThat(releases.listForProject(201L)).containsExactly(theirs);
          assertThat(artifacts.listForRelease(theirs.id())).hasSize(1);
          return null;
        });
  }

  @Test
  void alertRuleAndDestinationRepositoriesNeverCrossOrganizations() {
    JdbcAlertRuleRepository rules = app.getBean(JdbcAlertRuleRepository.class);
    JdbcAlertDestinationRepository destinations = app.getBean(JdbcAlertDestinationRepository.class);
    ObjectMapper mapper = app.getBean(ObjectMapper.class);
    long theirRule =
        organization
            .runAs(
                2L,
                () ->
                    rules.create(
                        201L, "b", mapper.createObjectNode(), mapper.createObjectNode(), 1, true))
            .id();
    long theirDestination =
        organization
            .runAs(2L, () -> destinations.create(2L, DestinationKind.WEBHOOK, "b", "{}"))
            .id();

    organization.runAs(
        1L,
        () -> {
          assertThat(rules.listForProject(201L)).isEmpty();
          assertThat(rules.find(201L, theirRule)).isEmpty();
          assertThat(rules.delete(201L, theirRule)).isFalse();
          assertThat(destinations.listForOrg(2L)).isEmpty();
          assertThat(destinations.find(2L, theirDestination)).isEmpty();
          assertThat(destinations.setEnabled(2L, theirDestination, false)).isEmpty();
          assertThat(destinations.delete(2L, theirDestination)).isFalse();
          return null;
        });

    organization.runAs(
        2L,
        () -> {
          assertThat(rules.listForProject(201L)).hasSize(1);
          assertThat(destinations.listForOrg(2L)).hasSize(1);
          return null;
        });
  }

  @Test
  void userRoutingRepositoryNeverCrossesOrganizations() throws SQLException {
    JdbcUserAlertRoutingRepository routing = app.getBean(JdbcUserAlertRoutingRepository.class);
    JdbcAlertDestinationRepository destinations = app.getBean(JdbcAlertDestinationRepository.class);
    UUID user = UUID.randomUUID();
    PostgresSupport.execute(
        POSTGRES, "INSERT INTO users (id, email) VALUES ('" + user + "', 'routing@example.com')");
    long destination =
        organization
            .runAs(1L, () -> destinations.create(1L, DestinationKind.WEBHOOK, "routing", "{}"))
            .id();
    UserAlertRoutingOverride mine =
        organization.runAs(1L, () -> routing.upsert(1L, user, null, destination, Mode.ADDITIVE));

    organization.runAs(
        2L,
        () -> {
          assertThat(routing.listForUser(1L, user)).isEmpty();
          assertThat(routing.find(1L, user, mine.id())).isEmpty();
          assertThat(routing.update(1L, user, mine.id(), null, destination, Mode.REPLACE))
              .isEmpty();
          assertThat(routing.delete(1L, user, mine.id())).isFalse();
          return null;
        });

    assertThat(organization.runAs(1L, () -> routing.listForUser(1L, user))).containsExactly(mine);
  }

  @Test
  void issueAndSlackRepositoriesNeverCrossOrganizations() throws SQLException {
    JdbcIssueRepository issues = app.getBean(JdbcIssueRepository.class);
    JdbcSlackWorkspaceRepository slack = app.getBean(JdbcSlackWorkspaceRepository.class);
    PostgresSupport.execute(
        POSTGRES,
        "INSERT INTO issues (id, project_id, fingerprint, status, level, title, first_seen_at,"
            + " last_seen_at, occurrence_count) VALUES (900, 201, 'f', 'unresolved', 'error',"
            + " 't', NOW(), NOW(), 1)");
    // The install callback writes without an organization, so the row is planted as the owner.
    PostgresSupport.execute(
        POSTGRES,
        "INSERT INTO slack_workspaces (slack_team_id, slack_team_name, install_token_encrypted,"
            + " org_id) VALUES ('TB', 'B', '"
            + Base64.getEncoder()
                .encodeToString(
                    app.getBean(SecretCipher.class).encrypt("tok".getBytes(StandardCharsets.UTF_8)))
            + "', 2)");

    organization.runAs(
        1L,
        () -> {
          assertThat(issues.findByProjectAndId(201L, 900L)).isEmpty();
          assertThat(issues.updateStatus(201L, 900L, Issue.Status.RESOLVED)).isEmpty();
          assertThat(slack.listForOrg(2L)).isEmpty();
          return null;
        });

    organization.runAs(
        2L,
        () -> {
          assertThat(issues.findByProjectAndId(201L, 900L))
              .hasValueSatisfying(
                  issue -> assertThat(issue.status()).isEqualTo(Issue.Status.UNRESOLVED));
          assertThat(slack.listForOrg(2L)).hasSize(1);
          return null;
        });
  }

  @Test
  void aWriteIntoAnotherOrganizationIsRefusedAndRolledBack() throws SQLException {
    JdbcReleaseRepository releases = app.getBean(JdbcReleaseRepository.class);

    assertThatThrownBy(
            () ->
                organization.runAs(
                    1L, () -> releases.create(201L, ReleaseInput.versionOnly("intruder"))))
        .satisfies(e -> assertThat(PostgresSupport.sqlState(e)).isEqualTo("42501"));

    assertThat(
            PostgresSupport.value(
                POSTGRES, "SELECT count(*) FROM releases WHERE version = 'intruder'"))
        .isEqualTo("0");
    assertThat(organization.runAs(1L, () -> releases.listForProject(101L))).isEmpty();
  }

  @Test
  void tenantScopedCallsWithoutAnOrganizationAreRefused() {
    List<ThrowingCallable> calls =
        List.of(
            () -> app.getBean(JdbcReleaseRepository.class).listForProject(101L),
            () -> app.getBean(JdbcSourceMapArtifactRepository.class).listForRelease(1L),
            () -> app.getBean(JdbcAlertRuleRepository.class).listForProject(101L),
            () -> app.getBean(JdbcAlertDestinationRepository.class).listForOrg(1L),
            () -> app.getBean(JdbcSlackWorkspaceRepository.class).listForOrg(1L),
            () -> app.getBean(JdbcIssueRepository.class).findByProjectAndId(101L, 1L),
            () ->
                app.getBean(JdbcUserAlertRoutingRepository.class)
                    .listForUser(1L, UUID.randomUUID()));

    calls.forEach(call -> assertThatThrownBy(call).isInstanceOf(IllegalStateException.class));
  }

  // ── owner sanity ────────────────────────────────────────────────────────

  @Test
  void ownerRoleAlwaysSeesEverythingBecauseBypassRlsIsImplicitForSuperuser() throws Exception {
    // This is documentation-via-test: it's WHY we need the app role for real RLS coverage.
    try (Connection conn = ownerDs.getConnection()) {
      assertThat(projectIds(conn)).contains(101L, 201L);
    }
  }

  // ── helpers ─────────────────────────────────────────────────────────────

  private static HikariDataSource pool(String user, String password) {
    HikariConfig cfg = new HikariConfig();
    cfg.setJdbcUrl(POSTGRES.getJdbcUrl());
    cfg.setUsername(user);
    cfg.setPassword(password);
    cfg.setMaximumPoolSize(2);
    return new HikariDataSource(cfg);
  }

  private static void setOrgContext(Connection conn, long orgId) throws SQLException {
    try (Statement st = conn.createStatement()) {
      st.execute("SET arguslog.org_id = '" + orgId + "'");
    }
  }

  private static List<Long> projectIds(Connection conn) throws SQLException {
    List<Long> out = new java.util.ArrayList<>();
    try (Statement st = conn.createStatement();
        ResultSet rs = st.executeQuery("SELECT id FROM projects ORDER BY id")) {
      while (rs.next()) out.add(rs.getLong(1));
    }
    return out;
  }
}

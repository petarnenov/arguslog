package org.arguslog.worker.retention.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import org.arguslog.worker.retention.application.port.OrgRetentionRepository;
import org.arguslog.worker.retention.domain.OrgRetention;
import org.arguslog.worker.support.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcOrgRetentionRepositoryTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static HikariDataSource dataSource;
  private static ApplicationContext context;
  private static OrgRetentionRepository repo;

  @BeforeAll
  static void boot() {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(POSTGRES.getJdbcUrl());
    config.setUsername(POSTGRES.getUsername());
    config.setPassword(POSTGRES.getPassword());
    dataSource = new HikariDataSource(config);
    PostgresSupport.migrate(POSTGRES);
    context = PostgresSupport.context(POSTGRES);
    repo = context.getBean(JdbcOrgRetentionRepository.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) context.close();
    if (dataSource != null) dataSource.close();
  }

  @BeforeEach
  void truncate() throws Exception {
    execute("TRUNCATE organizations RESTART IDENTITY CASCADE");
    execute("DELETE FROM users WHERE email LIKE 'retention-test-%'");
  }

  @Test
  void regularTierOrgIsBelowOneYearFloor() throws Exception {
    insertOrg(1L, "regular", null);

    List<OrgRetention> below = repo.orgsBelowFloor(Duration.ofDays(365));

    assertThat(below).containsExactly(new OrgRetention(1L, Duration.ofDays(30)));
  }

  @Test
  void platinumTierIsAtFloorAndExcluded() throws Exception {
    insertOrg(1L, "platinum", null);

    List<OrgRetention> below = repo.orgsBelowFloor(Duration.ofDays(365));

    assertThat(below).isEmpty();
  }

  @Test
  void overrideShortenedBelowDefaultIsHonored() throws Exception {
    insertOrg(1L, "platinum", 60);

    List<OrgRetention> below = repo.orgsBelowFloor(Duration.ofDays(365));

    assertThat(below).containsExactly(new OrgRetention(1L, Duration.ofDays(60)));
  }

  @Test
  void overrideAtFloorIsExcluded() throws Exception {
    insertOrg(1L, "regular", 365);

    List<OrgRetention> below = repo.orgsBelowFloor(Duration.ofDays(365));

    assertThat(below).isEmpty();
  }

  @Test
  void mixedOrgListReturnsOnlyThoseBelowFloor() throws Exception {
    insertOrg(1L, "regular", null);
    insertOrg(2L, "gold", null);
    insertOrg(3L, "platinum", null);
    insertOrg(4L, "platinum", 90);

    List<OrgRetention> below = repo.orgsBelowFloor(Duration.ofDays(365));

    assertThat(below)
        .containsExactlyInAnyOrder(
            new OrgRetention(1L, Duration.ofDays(30)),
            new OrgRetention(2L, Duration.ofDays(90)),
            new OrgRetention(4L, Duration.ofDays(90)));
  }

  @Test
  void aDatabaseFailureIsReported() throws Exception {
    execute("ALTER TABLE org_members RENAME TO org_members_away");
    try {
      assertThatThrownBy(() -> repo.orgsBelowFloor(Duration.ofDays(365)))
          .isExactlyInstanceOf(RuntimeException.class)
          .hasMessage("Failed to read org retention");
    } finally {
      execute("ALTER TABLE org_members_away RENAME TO org_members");
    }
  }

  private static void insertOrg(long id, String tier, Integer overrideDays) throws Exception {
    // V30+: users.tier; seed a user with that tier and own the org so the JOIN through the
    // primary owner returns the desired effective tier.
    java.util.UUID owner = new java.util.UUID(0L, id);
    try (Connection conn = dataSource.getConnection()) {
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO users (id, email, display_name, tier)"
                  + " VALUES (?, ?, ?, ?::org_tier)")) {
        stmt.setObject(1, owner);
        stmt.setString(2, "retention-test-" + id + "@example.com");
        stmt.setString(3, "owner-" + id);
        stmt.setString(4, tier);
        stmt.execute();
      }
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO organizations (id, slug, name, retention_days_override)"
                  + " VALUES (?, ?, ?, ?)")) {
        stmt.setLong(1, id);
        stmt.setString(2, "org-" + id);
        stmt.setString(3, "Org " + id);
        if (overrideDays == null) stmt.setNull(4, java.sql.Types.INTEGER);
        else stmt.setInt(4, overrideDays);
        stmt.execute();
      }
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO org_members (org_id, user_id, role)"
                  + " VALUES (?, ?, 'owner'::org_role)")) {
        stmt.setLong(1, id);
        stmt.setObject(2, owner);
        stmt.execute();
      }
    }
  }

  private static void execute(String sql) throws SQLException {
    try (Connection conn = dataSource.getConnection();
        Statement statement = conn.createStatement()) {
      statement.execute(sql);
    }
  }
}

package org.arguslog.worker.tier.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.arguslog.worker.support.PostgresSupport;
import org.arguslog.worker.tier.application.port.TierExpiryRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcTierExpiryRepositoryTest {

  private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");
  private static final Instant PAST = NOW.minusSeconds(60);
  private static final Instant FUTURE = NOW.plusSeconds(60);

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static TierExpiryRepository repository;

  @BeforeAll
  static void boot() {
    PostgresSupport.migrate(POSTGRES);
    context = PostgresSupport.context(POSTGRES);
    repository = context.getBean(JdbcTierExpiryRepository.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) context.close();
  }

  @BeforeEach
  void seed() throws SQLException {
    execute("TRUNCATE organizations, users CASCADE");
    execute(
        "INSERT INTO organizations (id, slug, name) VALUES (1, 'one', 'One'), (2, 'two', 'Two'),"
            + " (3, 'three', 'Three')");
  }

  @Test
  void anExpiredTierIsDowngradedAndOnlyTheOwnedOrgsAreReturned() throws SQLException {
    UUID expired = user("gold", PAST);
    member(1, expired, "owner");
    member(2, expired, "owner");
    member(3, expired, "member");

    assertThat(repository.downgradeExpiredTiers(NOW)).containsExactlyInAnyOrder(1L, 2L);
    assertThat(tierOf(expired)).isEqualTo("regular:none");
    assertThat(repository.downgradeExpiredTiers(NOW)).isEmpty();
  }

  @Test
  void aTierThatHasNotExpiredOrNeverExpiresIsKept() throws SQLException {
    UUID later = user("gold", FUTURE);
    UUID permanent = user("platinum", null);
    member(1, later, "owner");
    member(2, permanent, "owner");

    assertThat(repository.downgradeExpiredTiers(NOW)).isEmpty();
    assertThat(tierOf(later)).isEqualTo("gold:set");
    assertThat(tierOf(permanent)).isEqualTo("platinum:none");
  }

  @Test
  void aDatabaseFailureIsReportedWithoutTheTimestamp() throws SQLException {
    execute("ALTER TABLE org_members RENAME TO org_members_away");
    try {
      assertThatThrownBy(() -> repository.downgradeExpiredTiers(NOW))
          .isExactlyInstanceOf(RuntimeException.class)
          .hasMessage("Tier expiry downgrade failed");
    } finally {
      execute("ALTER TABLE org_members_away RENAME TO org_members");
    }
  }

  private static UUID user(String tier, Instant expiresAt) throws SQLException {
    UUID id = UUID.randomUUID();
    execute(
        "INSERT INTO users (id, email, tier, tier_expires_at) VALUES (?, ?, ?::org_tier, ?)",
        id,
        id + "@example.test",
        tier,
        expiresAt == null ? null : OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC));
    return id;
  }

  private static void member(long orgId, UUID userId, String role) throws SQLException {
    execute(
        "INSERT INTO org_members (org_id, user_id, role) VALUES (?, ?, ?::org_role)",
        orgId,
        userId,
        role);
  }

  private static String tierOf(UUID userId) throws SQLException {
    try (Connection connection =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        PreparedStatement statement =
            connection.prepareStatement(
                "SELECT tier::text || CASE WHEN tier_expires_at IS NULL THEN ':none'"
                    + " ELSE ':set' END FROM users WHERE id = ?")) {
      statement.setObject(1, userId);
      try (ResultSet rows = statement.executeQuery()) {
        rows.next();
        return rows.getString(1);
      }
    }
  }

  private static void execute(String sql, Object... arguments) throws SQLException {
    try (Connection connection =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < arguments.length; i++) {
        statement.setObject(i + 1, arguments[i]);
      }
      statement.execute();
    }
  }
}

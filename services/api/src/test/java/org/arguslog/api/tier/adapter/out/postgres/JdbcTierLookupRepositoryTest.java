package org.arguslog.api.tier.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import java.time.Instant;
import java.util.UUID;
import org.arguslog.api.testsupport.PostgresSupport;
import org.arguslog.api.tier.application.port.TierLookupRepository.TierGrantSnapshot;
import org.arguslog.billing.PlanTier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcTierLookupRepositoryTest {

  private static final UUID GOLD = UUID.randomUUID();
  private static final UUID SILVER = UUID.randomUUID();
  private static final UUID PLATINUM_ADMIN = UUID.randomUUID();
  private static final UUID LAPSED = UUID.randomUUID();
  private static final Instant GRANT_END = Instant.parse("2099-01-01T00:00:00Z");

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static JdbcTierLookupRepository repository;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    seed();
    context = PostgresSupport.context(POSTGRES);
    repository = context.getBean(JdbcTierLookupRepository.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @Test
  void anOrganizationTakesTheHighestTierAmongItsOwnersOnly() {
    assertThat(repository.findTier(1L)).contains(PlanTier.GOLD);
  }

  @Test
  void anOrganizationWithoutAnOwnerHasNoTier() {
    assertThat(repository.findTier(2L)).isEmpty();
  }

  @Test
  void aUsersTierIsReadAndAnUnknownUserHasNone() {
    assertThat(repository.findTierForUser(SILVER)).contains(PlanTier.SILVER);
    assertThat(repository.findTierForUser(UUID.randomUUID())).isEmpty();
  }

  @Test
  void anUnexpiredGrantCarriesItsExpiryReasonAndGranter() {
    assertThat(repository.findActiveTierGrant(GOLD))
        .contains(new TierGrantSnapshot(GRANT_END, "beta tester", "silver@example.test"));
  }

  @Test
  void anExpiredAbsentOrUnknownGrantIsNotActive() {
    assertThat(repository.findActiveTierGrant(LAPSED)).isEmpty();
    assertThat(repository.findActiveTierGrant(SILVER)).isEmpty();
    assertThat(repository.findActiveTierGrant(UUID.randomUUID())).isEmpty();
  }

  private static void seed() throws Exception {
    PostgresSupport.execute(
        POSTGRES,
        user(SILVER, "silver", "silver"),
        user(GOLD, "gold", "gold"),
        user(PLATINUM_ADMIN, "admin", "platinum"),
        user(LAPSED, "lapsed", "regular"),
        "UPDATE users SET tier_expires_at = '"
            + GRANT_END
            + "', tier_reason = 'beta tester', tier_granted_by = '"
            + SILVER
            + "' WHERE id = '"
            + GOLD
            + "'",
        "UPDATE users SET tier_expires_at = NOW() - INTERVAL '1 day' WHERE id = '" + LAPSED + "'",
        "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme'), (2, 'orphan', 'O')",
        member(1, SILVER, "owner"),
        member(1, GOLD, "owner"),
        member(1, PLATINUM_ADMIN, "admin"),
        member(2, PLATINUM_ADMIN, "member"));
  }

  private static String user(UUID id, String name, String tier) {
    return "INSERT INTO users (id, email, tier) VALUES ('%s', '%s@example.test', '%s')"
        .formatted(id, name, tier);
  }

  private static String member(long orgId, UUID userId, String role) {
    return "INSERT INTO org_members (org_id, user_id, role) VALUES (%d, '%s', '%s')"
        .formatted(orgId, userId, role);
  }
}

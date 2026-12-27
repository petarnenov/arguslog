package org.arguslog.api.admin.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.micronaut.context.ApplicationContext;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.arguslog.api.admin.domain.AdminAuditEntry;
import org.arguslog.api.admin.domain.AdminOrgRow;
import org.arguslog.api.admin.domain.AdminStats;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Regression: production threw {@code PSQLException: No value specified for parameter 5} on {@code
 * GET /api/v1/admin/orgs} because {@link JdbcAdminQueryRepository#listOrgs} bound four params for a
 * five-{@code ?} query (the leading {@code ?::text IS NULL} guard was missed). The test fires every
 * code path the controller exercises — listing with no search, searching with a filter, paging — so
 * a future copy-paste regression on the bind list fails locally.
 */
@Testcontainers
class JdbcAdminQueryRepositoryTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static JdbcAdminQueryRepository repository;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    context = PostgresSupport.context(POSTGRES);
    repository = context.getBean(JdbcAdminQueryRepository.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @BeforeEach
  void clean() throws SQLException {
    PostgresSupport.execute(POSTGRES, "TRUNCATE organizations, users RESTART IDENTITY CASCADE");
  }

  @Test
  void listOrgsReturnsAllRowsWhenSearchIsBlank() {
    seed("acme", "Acme Inc");
    seed("globex", "Globex");

    List<AdminOrgRow> rows = repository.listOrgs(null, 0, 20);

    assertThat(rows).extracting(AdminOrgRow::slug).containsExactlyInAnyOrder("acme", "globex");
    assertThat(repository.countOrgs(null)).isEqualTo(2);
  }

  @Test
  void listOrgsFiltersBySlugOrNameSubstring() {
    seed("acme", "Acme Inc");
    seed("globex", "Globex");
    seed("initech", "Initech");

    assertThat(repository.listOrgs("ini", 0, 20))
        .extracting(AdminOrgRow::slug)
        .containsExactly("initech");
    assertThat(repository.countOrgs("ini")).isEqualTo(1);
  }

  @Test
  void listOrgsAppliesLimitAndOffsetForPaging() {
    seed("a", "A");
    seed("b", "B");
    seed("c", "C");

    List<AdminOrgRow> first = repository.listOrgs(null, 0, 2);
    List<AdminOrgRow> second = repository.listOrgs(null, 2, 2);

    assertThat(first).hasSize(2);
    assertThat(second).hasSize(1);
    assertThat(repository.countOrgs(null)).isEqualTo(3);
  }

  @Test
  void usersAreSearchedLiterallyCountedAndPaged() throws Exception {
    UUID owner = user("a_b@example.com", "Owner", "gold");
    user("axb@example.com", null, "regular");
    seed("acme", "Acme");
    member("acme", owner, "owner");

    assertThat(repository.listUsers("A_B", 0, 10))
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.userId()).isEqualTo(owner);
              assertThat(row.displayName()).isEqualTo("Owner");
              assertThat(row.ownedOrgs()).isEqualTo(1);
              assertThat(row.memberOrgs()).isZero();
              assertThat(row.highestPlan()).isEqualTo("gold");
              assertThat(row.createdAt()).isNotNull();
            });
    assertThat(repository.countUsers("a_b")).isEqualTo(1);
    assertThat(repository.countUsers(" ")).isEqualTo(2);
    assertThat(repository.listUsers(null, 1, 10)).hasSize(1);
    assertThat(repository.listUsers("axb", 0, 10))
        .singleElement()
        .satisfies(row -> assertThat(row.displayName()).isNull());
  }

  @Test
  void orgWithoutOwnerKeepsItsOwnerColumnsNull() throws Exception {
    seed("acme", "Acme");
    long id = repository.listOrgs(null, 0, 1).get(0).orgId();

    assertThat(repository.getOrg(id))
        .hasValueSatisfying(
            row -> {
              assertThat(row.slug()).isEqualTo("acme");
              assertThat(row.tier()).isNull();
              assertThat(row.ownerId()).isNull();
              assertThat(row.ownerEmail()).isNull();
              assertThat(row.tierExpiresAt()).isNull();
              assertThat(row.tierReason()).isNull();
              assertThat(row.tierGrantedByEmail()).isNull();
              assertThat(row.members()).isZero();
              assertThat(row.events30d()).isZero();
            });
    assertThat(repository.getOrg(id + 999)).isEmpty();
  }

  @Test
  void grantIsReadBackAndRevoked() throws Exception {
    UUID staff = user("staff@example.com", "Staff", "regular");
    UUID customer = user("customer@example.com", "Customer", "regular");
    Instant until = Instant.parse("2099-01-01T00:00:00Z");

    repository.recordUserGrant(customer, "GOLD", until, staff, "trial");

    assertThat(repository.findActiveUserBonus(customer))
        .hasValueSatisfying(
            grant -> {
              assertThat(grant.until()).isEqualTo(until);
              assertThat(grant.grantedAt()).isNotNull();
              assertThat(grant.grantedBy()).isEqualTo(staff);
              assertThat(grant.grantedByEmail()).isEqualTo("staff@example.com");
              assertThat(grant.reason()).isEqualTo("trial");
            });
    assertThat(repository.stats().activeBonusGrants()).isEqualTo(1);

    repository.revokeUserGrant(customer);

    assertThat(repository.findActiveUserBonus(customer)).isEmpty();
    assertThat(repository.listUsers("customer", 0, 1).get(0).highestPlan()).isEqualTo("regular");
  }

  @Test
  void openEndedAndExpiredGrantsAreNotActiveBonuses() throws Exception {
    UUID customer = user("customer@example.com", "Customer", "regular");

    repository.recordUserGrant(customer, "silver", null, null, null);
    assertThat(repository.findActiveUserBonus(customer)).isEmpty();

    repository.recordUserGrant(
        customer, "silver", Instant.parse("2000-01-01T00:00:00Z"), null, null);
    assertThat(repository.findActiveUserBonus(customer)).isEmpty();
  }

  @Test
  void auditEntriesAreListedNewestFirstWithAnEmptyPayloadByDefault() throws Exception {
    PostgresSupport.execute(POSTGRES, "TRUNCATE admin_audit_log");
    UUID staff = user("staff@example.com", "Staff", "regular");

    repository.writeAudit(staff, "staff@example.com", "grant", "user", "1", "{\"tier\": \"gold\"}");
    Thread.sleep(5);
    repository.writeAudit(staff, "staff@example.com", "revoke", "user", "1", null);

    assertThat(repository.countAudit()).isEqualTo(2);
    assertThat(repository.listAudit(0, 10))
        .extracting(AdminAuditEntry::action, AdminAuditEntry::payloadJson)
        .containsExactly(tuple("revoke", "{}"), tuple("grant", "{\"tier\": \"gold\"}"));
    assertThat(repository.listAudit(1, 10))
        .singleElement()
        .satisfies(entry -> assertThat(entry.adminUser()).isEqualTo(staff));
  }

  @Test
  void statsCountTheTenantsByPlanAndTheirEvents() throws Exception {
    UUID owner = user("owner@example.com", "Owner", "gold");
    seed("acme", "Acme");
    member("acme", owner, "owner");
    seed("ownerless", "Ownerless");
    project("acme", 901);
    PostgresSupport.execute(
        POSTGRES,
        "INSERT INTO issues (id, project_id, fingerprint, status, level, title, first_seen_at,"
            + " last_seen_at, occurrence_count) VALUES (901, 901, 'f', 'unresolved', 'error', 't',"
            + " NOW(), NOW(), 1)",
        "INSERT INTO events (id, issue_id, project_id, received_at, payload) VALUES"
            + " (gen_random_uuid(), 901, 901, NOW(), '{}'),"
            + " (gen_random_uuid(), 901, 901, NOW() - INTERVAL '10 days', '{}')");

    AdminStats stats = repository.stats();

    assertThat(stats.totalUsers()).isEqualTo(1);
    assertThat(stats.totalOrgs()).isEqualTo(2);
    assertThat(stats.totalProjects()).isEqualTo(1);
    assertThat(stats.totalIssues()).isEqualTo(1);
    assertThat(stats.orgsByPlan())
        .containsExactlyInAnyOrderEntriesOf(Map.of("gold", 1L, "regular", 1L));
    assertThat(stats.events7d()).isEqualTo(1);
    assertThat(stats.events30d()).isEqualTo(2);
  }

  @Test
  void aCountThatFailsAnswersZeroWithoutSpoilingTheOthers() throws Exception {
    UUID customer = user("customer@example.com", "Customer", "regular");
    repository.recordUserGrant(customer, "gold", Instant.parse("2099-01-01T00:00:00Z"), null, null);
    seed("acme", "Acme");
    project("acme", 902);
    PostgresSupport.execute(
        POSTGRES,
        "CREATE ROLE stats_role LOGIN PASSWORD 'stats_pwd'",
        "GRANT USAGE ON SCHEMA public TO stats_role",
        "GRANT SELECT ON ALL TABLES IN SCHEMA public TO stats_role",
        "REVOKE SELECT ON projects, events FROM stats_role");

    try (ApplicationContext restricted =
        PostgresSupport.context(
            POSTGRES,
            Map.of(
                "datasources.default.username", "stats_role",
                "datasources.default.password", "stats_pwd",
                "flyway.datasources.default.enabled", false))) {
      AdminStats stats = restricted.getBean(JdbcAdminQueryRepository.class).stats();

      assertThat(stats.totalUsers()).isEqualTo(1);
      assertThat(stats.totalOrgs()).isEqualTo(1);
      assertThat(stats.totalProjects()).isZero();
      assertThat(stats.activeBonusGrants()).isEqualTo(1);
      assertThat(stats.events7d()).isZero();
      assertThat(stats.events30d()).isZero();
    }
  }

  private static void seed(String slug, String name) {
    // V27+: organizations.plan dropped — plan lives on users now.
    execute("INSERT INTO organizations (slug, name) VALUES ('" + slug + "', '" + name + "')");
  }

  private static UUID user(String email, String displayName, String tier) {
    UUID id = UUID.randomUUID();
    String name = displayName == null ? "NULL" : "'" + displayName + "'";
    execute(
        "INSERT INTO users (id, email, display_name, tier) VALUES ('%s', '%s', %s, '%s')"
            .formatted(id, email, name, tier));
    return id;
  }

  private static void member(String slug, UUID userId, String role) {
    execute(
        "INSERT INTO org_members (org_id, user_id, role)"
            + " SELECT id, '%s', '%s' FROM organizations WHERE slug = '%s'"
                .formatted(userId, role, slug));
  }

  private static void project(String slug, long projectId) {
    execute(
        "INSERT INTO projects (id, org_id, slug, name, platform)"
            + " SELECT %d, id, 'web', 'Web', 'java' FROM organizations WHERE slug = '%s'"
                .formatted(projectId, slug));
  }

  private static void execute(String sql) {
    try {
      PostgresSupport.execute(POSTGRES, sql);
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }
}

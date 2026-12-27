package org.arguslog.api.auth.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.arguslog.api.auth.application.port.PatRepository.PatRow;
import org.arguslog.api.auth.domain.PersonalAccessToken;
import org.arguslog.api.security.domain.PatScope;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcPatRepositoryTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000002");

  private static ApplicationContext context;
  private static JdbcPatRepository repository;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    seed();
    context = PostgresSupport.context(POSTGRES);
    repository = context.getBean(JdbcPatRepository.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @BeforeEach
  void clean() throws Exception {
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "TRUNCATE personal_access_tokens RESTART IDENTITY CASCADE");
    }
  }

  @Test
  void createReturnsPersistedRow() {
    PersonalAccessToken out =
        repository.create(USER, "ci-bot", "PREFIX01", "$argon2id$v=19$...", null, null);
    assertThat(out.id()).isPositive();
    assertThat(out.userId()).isEqualTo(USER);
    assertThat(out.name()).isEqualTo("ci-bot");
    assertThat(out.prefix()).isEqualTo("PREFIX01");
    assertThat(out.expiresAt()).isNull();
    assertThat(out.lastUsedAt()).isNull();
    // null scopes on the wire round-trips as null (implicit-all contract).
    assertThat(out.scopes()).isNull();
  }

  @Test
  void createWithExplicitScopesRoundTripsThroughTextArray() {
    Set<PatScope> requested = EnumSet.of(PatScope.RELEASES_WRITE, PatScope.SOURCEMAPS_WRITE);
    PersonalAccessToken out = repository.create(USER, "ci-bot", "PREFIXSC", "$h$", null, requested);

    assertThat(out.scopes()).containsExactlyInAnyOrderElementsOf(requested);
    PatRow round = repository.findByPrefix("PREFIXSC").orElseThrow();
    assertThat(round.token().scopes()).containsExactlyInAnyOrderElementsOf(requested);
  }

  @Test
  void duplicatePrefixIsRejected() {
    repository.create(USER, "a", "DUPLICATE01".substring(0, 8), "$h$", null, null);
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> repository.create(USER, "b", "DUPLICATE01".substring(0, 8), "$h$", null, null))
        .satisfies(e -> assertThat(PostgresSupport.sqlState(e)).isEqualTo("23505"));
  }

  @Test
  void findByPrefixReturnsTokenAndStoredHash() {
    repository.create(USER, "ci", "FINDABLE", "$h$found", null, null);
    Optional<PatRow> found = repository.findByPrefix("FINDABLE");
    assertThat(found).isPresent();
    assertThat(found.orElseThrow().tokenHash()).isEqualTo("$h$found");
  }

  @Test
  void recordUsageBumpsLastUsedAt() {
    PersonalAccessToken created = repository.create(USER, "ci", "USAGE001", "$h$", null, null);
    Instant when = Instant.parse("2026-05-05T12:00:00Z");
    repository.recordUsage(created.id(), when);

    PersonalAccessToken refetched = repository.listForUser(USER).get(0);
    assertThat(refetched.lastUsedAt()).isEqualTo(when);
  }

  @Test
  void deleteScopedToOwner() {
    PersonalAccessToken created = repository.create(USER, "ci", "DEL00001", "$h$", null, null);
    assertThat(repository.deleteForUser(OTHER, created.id())).isFalse();
    assertThat(repository.deleteForUser(USER, created.id())).isTrue();
    assertThat(repository.findByPrefix("DEL00001")).isEmpty();
  }

  @Test
  void listForUserReturnsOnlyOwnTokensNewestFirst() throws Exception {
    repository.create(USER, "old", "OLDPREF1", "$h$", null, null);
    Thread.sleep(5);
    repository.create(USER, "new", "NEWPREF1", "$h$", null, null);
    repository.create(OTHER, "other", "OTHEPREF", "$h$", null, null);

    List<PersonalAccessToken> mine = repository.listForUser(USER);
    assertThat(mine).extracting(PersonalAccessToken::name).containsExactly("new", "old");
  }

  // ── helpers ─────────────────────────────────────────────────────────────

  private static void seed() throws Exception {
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      try (PreparedStatement s =
          conn.prepareStatement("INSERT INTO users (id, email) VALUES (?, ?)")) {
        s.setObject(1, USER);
        s.setString(2, "user@example.com");
        s.execute();
        s.setObject(1, OTHER);
        s.setString(2, "other@example.com");
        s.execute();
      }
    }
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}

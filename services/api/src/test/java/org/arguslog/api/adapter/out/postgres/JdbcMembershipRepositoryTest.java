package org.arguslog.api.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.UUID;
import org.arguslog.api.domain.Member;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcMembershipRepositoryTest {

  private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000002");

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static JdbcMembershipRepository repository;
  private static JdbcUserRepository users;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    seed();
    context = PostgresSupport.context(POSTGRES);
    repository = context.getBean(JdbcMembershipRepository.class);
    users = context.getBean(JdbcUserRepository.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @Test
  void recognizesActualMember() {
    assertThat(repository.userIsMemberOfOrg(ALICE, 1L)).isTrue();
  }

  @Test
  void rejectsNonMember() {
    assertThat(repository.userIsMemberOfOrg(BOB, 1L)).isFalse();
  }

  @Test
  void rejectsMemberOfDifferentOrg() {
    assertThat(repository.userIsMemberOfOrg(ALICE, 999L)).isFalse();
  }

  @Test
  void listMembersFlagsUnseenInviteeAsPending() throws Exception {
    // Org 2 carries two members: PAULA — placeholder from an invite, never logged in
    // (last_seen_at IS NULL) → pending; QUINN — signed-in member (last_seen_at = NOW()) → not
    // pending. Same SQL path covers both rows in one query so the boolean projection is exercised
    // both ways.
    UUID paula = UUID.fromString("00000000-0000-0000-0000-000000000010");
    UUID quinn = UUID.fromString("00000000-0000-0000-0000-000000000011");
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (2, 'pending-org', 'PendOrg')");
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO users (id, email, display_name, last_seen_at) VALUES (?, ?, ?, ?)")) {
        stmt.setObject(1, paula);
        stmt.setString(2, "paula@example.com");
        stmt.setString(3, null);
        stmt.setTimestamp(4, null);
        stmt.execute();
        stmt.setObject(1, quinn);
        stmt.setString(2, "quinn@example.com");
        stmt.setString(3, "Quinn");
        stmt.setTimestamp(4, new java.sql.Timestamp(System.currentTimeMillis()));
        stmt.execute();
      }
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO org_members (org_id, user_id, role, added_at) VALUES (?, ?,"
                  + " 'member'::org_role, ?)")) {
        // added_at controls ORDER BY — give Paula earlier ts so the assertion order is stable.
        stmt.setLong(1, 2L);
        stmt.setObject(2, paula);
        stmt.setTimestamp(3, java.sql.Timestamp.valueOf("2026-05-13 10:00:00"));
        stmt.execute();
        stmt.setLong(1, 2L);
        stmt.setObject(2, quinn);
        stmt.setTimestamp(3, java.sql.Timestamp.valueOf("2026-05-13 11:00:00"));
        stmt.execute();
      }
    }

    List<Member> members = repository.listMembersOf(2L);

    assertThat(members)
        .extracting(Member::userId, Member::displayName, Member::pending)
        .containsExactly(tuple(paula, null, true), tuple(quinn, "Quinn", false));
  }

  @Test
  void memberWritesReportWhetherTheyChangedARow() throws Exception {
    PostgresSupport.execute(
        POSTGRES, "INSERT INTO organizations (id, slug, name) VALUES (3, 'writes', 'Writes')");
    UUID member = users.createPlaceholder("writes@example.com");

    assertThat(repository.findPrimaryOwnerOfOrg(3L)).isEmpty();
    assertThat(repository.addMember(3L, member, "member")).isTrue();
    assertThat(repository.addMember(3L, member, "owner")).isFalse();
    assertThat(repository.userRoleInOrg(member, 3L)).contains("member");
    assertThat(repository.countOwnersOf(3L)).isZero();
    assertThat(repository.findPrimaryOwnedOrg(member)).isEmpty();

    assertThat(repository.updateRole(3L, member, "owner")).isTrue();
    assertThat(repository.countOwnersOf(3L)).isEqualTo(1);
    assertThat(repository.findPrimaryOwnerOfOrg(3L)).contains(member);
    assertThat(repository.findPrimaryOwnedOrg(member)).contains(3L);

    assertThat(repository.removeMember(3L, member)).isTrue();
    assertThat(repository.removeMember(3L, member)).isFalse();
    assertThat(repository.updateRole(3L, member, "owner")).isFalse();
    assertThat(repository.userRoleInOrg(member, 3L)).isEmpty();
  }

  @Test
  void upsertInsertsAFirstLoginAndThenUpdatesBySubject() throws Exception {
    UUID sub = UUID.randomUUID();
    users.upsertFromJwt(sub, "first@example.com", "First");
    users.upsertFromJwt(sub, "renamed@example.com", "Renamed");

    assertThat(users.findIdByEmail("renamed@example.com")).contains(sub);
    assertThat(users.findIdByEmail("first@example.com")).isEmpty();
    assertThat(
            PostgresSupport.value(
                POSTGRES, "SELECT display_name FROM users WHERE id = '" + sub + "'"))
        .isEqualTo("Renamed");
  }

  @Test
  void upsertAdoptsTheRowOfAnInvitedEmailWithItsMemberships() throws Exception {
    PostgresSupport.execute(
        POSTGRES, "INSERT INTO organizations (id, slug, name) VALUES (4, 'invite', 'Invite')");
    UUID placeholder = users.createPlaceholder("invited@example.com");
    repository.addMember(4L, placeholder, "member");
    UUID sub = UUID.randomUUID();

    users.upsertFromJwt(sub, "invited@example.com", "Ivy");

    assertThat(users.findIdByEmail("invited@example.com")).contains(sub);
    assertThat(repository.listMembersOf(4L))
        .extracting(Member::userId, Member::displayName, Member::pending)
        .containsExactly(tuple(sub, "Ivy", false));
  }

  @Test
  void upsertRunsItsStatementsInOneTransaction() throws Exception {
    logUserStatementTransactions();
    try {
      users.upsertFromJwt(UUID.randomUUID(), "atomic@example.com", "Atomic");

      assertThat(
              PostgresSupport.value(
                  POSTGRES, "SELECT count(*) || '/' || count(DISTINCT txid) FROM tx_log"))
          .isEqualTo("2/1");
    } finally {
      dropTransactionLog();
    }
  }

  @Test
  void aFailingInsertRollsTheWholeUpsertBack() throws Exception {
    logUserStatementTransactions();
    PostgresSupport.execute(
        POSTGRES,
        "CREATE FUNCTION refuse_insert() RETURNS trigger LANGUAGE plpgsql AS"
            + " $$ BEGIN RAISE EXCEPTION 'refused'; END $$",
        "CREATE TRIGGER users_refuse AFTER INSERT ON users FOR EACH ROW"
            + " EXECUTE FUNCTION refuse_insert()");
    try {
      assertThatThrownBy(
              () -> users.upsertFromJwt(UUID.randomUUID(), "refused@example.com", "Refused"))
          .satisfies(e -> assertThat(PostgresSupport.sqlState(e)).isEqualTo("P0001"));

      assertThat(PostgresSupport.value(POSTGRES, "SELECT count(*) FROM tx_log")).isEqualTo("0");
      assertThat(users.findIdByEmail("refused@example.com")).isEmpty();
    } finally {
      PostgresSupport.execute(POSTGRES, "DROP FUNCTION refuse_insert() CASCADE");
      dropTransactionLog();
    }
  }

  private static void logUserStatementTransactions() throws Exception {
    PostgresSupport.execute(
        POSTGRES,
        "CREATE TABLE tx_log (txid bigint)",
        "CREATE FUNCTION log_tx() RETURNS trigger LANGUAGE plpgsql AS"
            + " $$ BEGIN INSERT INTO tx_log VALUES (txid_current()); RETURN NULL; END $$",
        "CREATE TRIGGER users_tx_log BEFORE INSERT OR UPDATE ON users FOR EACH STATEMENT"
            + " EXECUTE FUNCTION log_tx()");
  }

  private static void dropTransactionLog() throws Exception {
    PostgresSupport.execute(POSTGRES, "DROP FUNCTION log_tx() CASCADE", "DROP TABLE tx_log");
  }

  private static void seed() throws Exception {
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      try (PreparedStatement stmt =
          conn.prepareStatement("INSERT INTO users (id, email, display_name) VALUES (?, ?, ?)")) {
        stmt.setObject(1, ALICE);
        stmt.setString(2, "alice@example.com");
        stmt.setString(3, "Alice");
        stmt.execute();
        stmt.setObject(1, BOB);
        stmt.setString(2, "bob@example.com");
        stmt.setString(3, "Bob");
        stmt.execute();
      }
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO org_members (org_id, user_id, role) VALUES (?, ?, 'member'::org_role)")) {
        stmt.setLong(1, 1L);
        stmt.setObject(2, ALICE);
        stmt.execute();
      }
    }
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}

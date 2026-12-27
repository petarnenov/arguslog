package org.arguslog.api.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.application.CursorCodec.LongCursor;
import org.arguslog.api.application.port.IssueRepository;
import org.arguslog.api.domain.Issue;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcIssueRepositoryTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static long organizationId;
  private static IssueRepository repository;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    seed();
    context = PostgresSupport.context(POSTGRES);
    repository =
        PostgresSupport.inOrganization(
            context,
            IssueRepository.class,
            context.getBean(JdbcIssueRepository.class),
            () -> organizationId);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @BeforeEach
  void primeOrgContext() throws Exception {
    organizationId = 1L; // tests query under the 'acme' org by default
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "TRUNCATE issues RESTART IDENTITY CASCADE");
    }
  }

  @Test
  void returnsIssuesOrderedByLastSeenDescIdDesc() {
    insertIssue("a", "error", "unresolved", Instant.parse("2026-05-05T10:00:00Z"));
    insertIssue("b", "error", "unresolved", Instant.parse("2026-05-05T12:00:00Z"));
    insertIssue("c", "error", "unresolved", Instant.parse("2026-05-05T11:00:00Z"));

    List<Issue> page =
        repository.page(
            101L,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            10);
    assertThat(page).extracting(Issue::fingerprint).containsExactly("b", "c", "a");
  }

  @Test
  void scopesToProjectId() {
    insertIssue("acme", "error", "unresolved", Instant.now(), 101L);
    insertIssue("other", "error", "unresolved", Instant.now(), 102L);

    List<Issue> page =
        repository.page(
            101L,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            10);
    assertThat(page).extracting(Issue::fingerprint).containsExactly("acme");
  }

  @Test
  void filtersByStatus() {
    insertIssue("u", "error", "unresolved", Instant.now());
    insertIssue("r", "error", "resolved", Instant.now().minusSeconds(60));
    insertIssue("i", "error", "ignored", Instant.now().minusSeconds(120));

    List<Issue> resolved =
        repository.page(
            101L,
            Optional.of(Issue.Status.RESOLVED),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            10);
    assertThat(resolved).extracting(Issue::fingerprint).containsExactly("r");
  }

  @Test
  void filtersByLevel() {
    insertIssue("err", "error", "unresolved", Instant.now());
    insertIssue("warn", "warning", "unresolved", Instant.now().minusSeconds(60));

    List<Issue> warnings =
        repository.page(
            101L,
            Optional.empty(),
            Optional.of(Issue.Level.WARNING),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            10);
    assertThat(warnings).extracting(Issue::fingerprint).containsExactly("warn");
  }

  @Test
  void cursorSeeksStrictlyPastTheGivenTuple() {
    Instant t = Instant.parse("2026-05-05T12:00:00Z");
    insertIssue("a", "error", "unresolved", t);
    insertIssue("b", "error", "unresolved", t); // same timestamp; tiebreak by id desc
    insertIssue("c", "error", "unresolved", t);

    List<Issue> first =
        repository.page(
            101L,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            2);
    assertThat(first).hasSize(2);
    Issue last = first.get(1);

    List<Issue> next =
        repository.page(
            101L,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.of(new LongCursor(last.lastSeenAt(), last.id())),
            10);
    assertThat(next).hasSize(1);
    assertThat(next.get(0).id()).isLessThan(last.id());
  }

  @Test
  void respectsLimit() {
    for (int i = 0; i < 5; i++) {
      insertIssue("fp-" + i, "error", "unresolved", Instant.now().plusSeconds(i));
    }
    List<Issue> page =
        repository.page(
            101L,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            3);
    assertThat(page).hasSize(3);
  }

  @Test
  void filtersBySearchTextOnTitle() {
    insertIssue("login-bug", "error", "unresolved", Instant.now(), 101L, "Login failed");
    insertIssue("checkout-bug", "error", "unresolved", Instant.now(), 101L, "Checkout error");

    List<Issue> match =
        repository.page(
            101L,
            Optional.empty(),
            Optional.empty(),
            Optional.of("login"),
            Optional.empty(),
            Optional.empty(),
            10);
    assertThat(match).extracting(Issue::fingerprint).containsExactly("login-bug");
  }

  @Test
  void filtersBySearchTextCaseInsensitive() {
    insertIssue("a", "error", "unresolved", Instant.now(), 101L, "RareWord here");

    List<Issue> match =
        repository.page(
            101L,
            Optional.empty(),
            Optional.empty(),
            Optional.of("rareWORD"),
            Optional.empty(),
            Optional.empty(),
            10);
    assertThat(match).hasSize(1);
  }

  @Test
  void filtersByAssigneeUuid() {
    java.util.UUID alice = java.util.UUID.randomUUID();
    java.util.UUID bob = java.util.UUID.randomUUID();
    insertUser(alice, "alice@example.com");
    insertUser(bob, "bob@example.com");
    insertIssueWithAssignee("a", alice);
    insertIssueWithAssignee("b", bob);
    insertIssueWithAssignee("u", null);

    List<Issue> mine =
        repository.page(
            101L,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.of(
                new org.arguslog.api.application.ListIssuesUseCase.AssigneeFilter.User(alice)),
            Optional.empty(),
            10);
    assertThat(mine).extracting(Issue::fingerprint).containsExactly("a");
  }

  @Test
  void filtersByAssigneeUnassigned() {
    java.util.UUID alice = java.util.UUID.randomUUID();
    insertUser(alice, "alice2@example.com");
    insertIssueWithAssignee("with-owner", alice);
    insertIssueWithAssignee("ownerless", null);

    List<Issue> unassigned =
        repository.page(
            101L,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.of(org.arguslog.api.application.ListIssuesUseCase.AssigneeFilter.UNASSIGNED),
            Optional.empty(),
            10);
    assertThat(unassigned).extracting(Issue::fingerprint).containsExactly("ownerless");
  }

  @Test
  void findAndUpdatesReturnTheStoredIssueWithAbsentColumnsNull() {
    insertIssue("a", "error", "unresolved", Instant.now());
    Issue stored =
        repository
            .page(
                101L,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                1)
            .get(0);

    assertThat(repository.findByProjectAndId(101L, stored.id())).contains(stored);
    assertThat(stored.culprit()).isNull();
    assertThat(stored.assigneeUserId()).isNull();
    assertThat(stored.firstSeenReleaseId()).isNull();
    assertThat(stored.firstSeenReleaseVersion()).isNull();
    assertThat(stored.aiAnalysis()).isNull();
    assertThat(stored.aiAnalysisModel()).isNull();
    assertThat(stored.aiAnalyzedAt()).isNull();

    assertThat(repository.updateStatus(101L, stored.id(), Issue.Status.RESOLVED))
        .hasValueSatisfying(i -> assertThat(i.status()).isEqualTo(Issue.Status.RESOLVED));
    java.util.UUID carol = java.util.UUID.randomUUID();
    insertUser(carol, "carol@example.com");
    assertThat(repository.updateAssignee(101L, stored.id(), carol))
        .hasValueSatisfying(i -> assertThat(i.assigneeUserId()).isEqualTo(carol));
    assertThat(repository.updateAssignee(101L, stored.id(), null))
        .hasValueSatisfying(i -> assertThat(i.assigneeUserId()).isNull());
    assertThat(repository.updateAiAnalysis(101L, stored.id(), "cause", "model-x"))
        .hasValueSatisfying(
            i -> {
              assertThat(i.aiAnalysis()).isEqualTo("cause");
              assertThat(i.aiAnalysisModel()).isEqualTo("model-x");
              assertThat(i.aiAnalyzedAt()).isNotNull();
            });
  }

  @Test
  void updatesOfAnUnknownIssueAreEmpty() {
    assertThat(repository.findByProjectAndId(101L, 9999L)).isEmpty();
    assertThat(repository.updateStatus(101L, 9999L, Issue.Status.IGNORED)).isEmpty();
    assertThat(repository.updateAssignee(101L, 9999L, null)).isEmpty();
    assertThat(repository.updateAiAnalysis(101L, 9999L, "x", "y")).isEmpty();
  }

  // ── helpers ─────────────────────────────────────────────────────────────

  private void insertIssue(String fingerprint, String level, String status, Instant lastSeen) {
    insertIssue(fingerprint, level, status, lastSeen, 101L);
  }

  @Test
  void listIntroducedInReleaseReturnsOnlyMatchingRows() {
    insertIssueWithReleaseId(
        "in-500-a", "error", "unresolved", Instant.parse("2026-05-05T10:00:00Z"), 101L, "A", 500L);
    insertIssueWithReleaseId(
        "in-500-b", "error", "unresolved", Instant.parse("2026-05-05T12:00:00Z"), 101L, "B", 500L);
    insertIssueWithReleaseId(
        "in-501", "error", "unresolved", Instant.parse("2026-05-05T11:00:00Z"), 101L, "C", 501L);
    insertIssueWithReleaseId(
        "no-release",
        "error",
        "unresolved",
        Instant.parse("2026-05-05T13:00:00Z"),
        101L,
        "D",
        null);

    List<Issue> in500 = repository.listIntroducedInRelease(101L, 500L, 50);
    assertThat(in500).extracting(Issue::fingerprint).containsExactly("in-500-b", "in-500-a");
    assertThat(in500)
        .allSatisfy(i -> assertThat(i.firstSeenReleaseId()).isEqualTo(500L))
        .allSatisfy(i -> assertThat(i.firstSeenReleaseVersion()).isEqualTo("v1.0.0"));

    List<Issue> in501 = repository.listIntroducedInRelease(101L, 501L, 50);
    assertThat(in501).extracting(Issue::fingerprint).containsExactly("in-501");

    List<Issue> empty = repository.listIntroducedInRelease(101L, 9999L, 50);
    assertThat(empty).isEmpty();
  }

  @Test
  void listIntroducedInReleaseScopesByProjectId() {
    insertIssueWithReleaseId(
        "in-500-acme",
        "error",
        "unresolved",
        Instant.parse("2026-05-05T10:00:00Z"),
        101L,
        "A",
        500L);
    // Same release_id (500) but a different project — should NOT come back when querying
    // through project 102. Defence-in-depth on top of RLS.
    organizationId = 2L;
    try {
      insertIssueWithReleaseId(
          "in-500-other",
          "error",
          "unresolved",
          Instant.parse("2026-05-05T11:00:00Z"),
          102L,
          "B",
          500L);
    } finally {
      organizationId = 1L;
    }

    assertThat(repository.listIntroducedInRelease(101L, 500L, 50))
        .extracting(Issue::fingerprint)
        .containsExactly("in-500-acme");
  }

  private void insertIssue(
      String fingerprint, String level, String status, Instant lastSeen, long projectId) {
    insertIssue(fingerprint, level, status, lastSeen, projectId, "Title for " + fingerprint);
  }

  private void insertIssue(
      String fingerprint,
      String level,
      String status,
      Instant lastSeen,
      long projectId,
      String title) {
    insertIssueWithReleaseId(fingerprint, level, status, lastSeen, projectId, title, null);
  }

  private void insertIssueWithReleaseId(
      String fingerprint,
      String level,
      String status,
      Instant lastSeen,
      long projectId,
      String title,
      Long releaseId) {
    String sql =
        """
        INSERT INTO issues (project_id, environment_id, fingerprint, status, level, title,
                            culprit, first_seen_at, last_seen_at, occurrence_count,
                            first_seen_release_id)
             VALUES (?, NULL, ?, ?::issue_status, ?::event_level, ?, NULL, ?, ?, 1, ?)
        """;
    try (Connection conn = PostgresSupport.connect(POSTGRES);
        PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.setLong(1, projectId);
      stmt.setString(2, fingerprint);
      stmt.setString(3, status);
      stmt.setString(4, level);
      stmt.setString(5, title);
      stmt.setTimestamp(6, java.sql.Timestamp.from(lastSeen));
      stmt.setTimestamp(7, java.sql.Timestamp.from(lastSeen));
      if (releaseId == null) {
        stmt.setNull(8, java.sql.Types.BIGINT);
      } else {
        stmt.setLong(8, releaseId);
      }
      stmt.execute();
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private void insertIssueWithAssignee(String fingerprint, java.util.UUID assignee) {
    String sql =
        """
        INSERT INTO issues (project_id, environment_id, fingerprint, status, level, title,
                            culprit, first_seen_at, last_seen_at, occurrence_count,
                            assignee_user_id)
             VALUES (101, NULL, ?, 'unresolved'::issue_status, 'error'::event_level,
                     'Title for ' || ?, NULL, NOW(), NOW(), 1, ?)
        """;
    try (Connection conn = PostgresSupport.connect(POSTGRES);
        PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.setString(1, fingerprint);
      stmt.setString(2, fingerprint);
      if (assignee == null) {
        stmt.setNull(3, java.sql.Types.OTHER);
      } else {
        stmt.setObject(3, assignee);
      }
      stmt.execute();
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private void insertUser(java.util.UUID id, String email) {
    try (Connection conn = PostgresSupport.connect(POSTGRES);
        PreparedStatement stmt =
            conn.prepareStatement("INSERT INTO users (id, email) VALUES (?, ?)")) {
      stmt.setObject(1, id);
      stmt.setString(2, email);
      stmt.execute();
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private static void seed() throws Exception {
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (2, 'other', 'Other')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (101, 1, 'web', 'Web', 'javascript')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (102, 2, 'web', 'Web', 'javascript')");
      // Two releases for the introduced-in-release test below.
      exec(conn, "INSERT INTO releases (id, project_id, version) VALUES (500, 101, 'v1.0.0')");
      exec(conn, "INSERT INTO releases (id, project_id, version) VALUES (501, 101, 'v1.0.1')");
    }
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}

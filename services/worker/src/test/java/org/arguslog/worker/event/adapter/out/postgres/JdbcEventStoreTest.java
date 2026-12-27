package org.arguslog.worker.event.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.arguslog.worker.event.application.port.EventRejectedException;
import org.arguslog.worker.event.application.port.EventStore;
import org.arguslog.worker.event.application.port.EventStore.PersistResult;
import org.arguslog.worker.event.domain.Fingerprint;
import org.arguslog.worker.event.domain.IncomingEvent;
import org.arguslog.worker.support.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcEventStoreTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static HikariDataSource dataSource;
  private static ApplicationContext context;
  private static EventStore store;

  @BeforeAll
  static void migrateAndSeed() throws Exception {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(POSTGRES.getJdbcUrl());
    config.setUsername(POSTGRES.getUsername());
    config.setPassword(POSTGRES.getPassword());
    dataSource = new HikariDataSource(config);

    PostgresSupport.migrate(POSTGRES);
    context = PostgresSupport.context(POSTGRES);
    seedProject(dataSource);
    store = context.getBean(JdbcEventStore.class);
  }

  @AfterAll
  static void tearDown() {
    if (context != null) context.close();
    if (dataSource != null) dataSource.close();
  }

  @AfterEach
  void cleanRows() throws Exception {
    try (Connection conn = dataSource.getConnection()) {
      exec(conn, "TRUNCATE events, issues RESTART IDENTITY CASCADE");
    }
  }

  @Test
  void firstEventCreatesIssueAndInsertsRow() throws Exception {
    IncomingEvent event = sampleEvent();
    Fingerprint fp = fingerprint("hash-1");

    PersistResult result = store.persist(event, fp, null);

    assertThat(result.newIssue()).isTrue();
    assertThat(result.issueId()).isPositive();
    assertThat(countEvents()).isEqualTo(1);
    assertThat(occurrenceCount(result.issueId())).isEqualTo(1L);
  }

  @Test
  void secondEventBumpsExistingIssueAndInsertsRow() {
    Fingerprint fp = fingerprint("hash-shared");
    PersistResult first = store.persist(sampleEvent(), fp, null);
    PersistResult second = store.persist(sampleEvent(), fp, null);

    assertThat(first.newIssue()).isTrue();
    assertThat(second.newIssue()).isFalse();
    assertThat(second.issueId()).isEqualTo(first.issueId());
    assertThat(occurrenceCount(first.issueId())).isEqualTo(2L);
    assertThat(countEvents()).isEqualTo(2);
  }

  @Test
  void duplicateEventIdIsIdempotent() {
    Fingerprint fp = fingerprint("hash-dupe");
    UUID eventId = UUID.randomUUID();
    Instant t = Instant.parse("2026-05-05T12:00:00Z");
    IncomingEvent event = new IncomingEvent(eventId, 101L, "pk", t, "{}", "ip", "ua");

    PersistResult first = store.persist(event, fp, null);
    // Same event id + same time — Redis redelivery scenario.
    PersistResult second = store.persist(event, fp, null);

    assertThat(first.issueId()).isEqualTo(second.issueId());
    assertThat(countEvents()).isEqualTo(1);
    assertThat(occurrenceCount(first.issueId())).isEqualTo(1L);
  }

  @Test
  void redeliveryOfALaterEventStillReportsAnExistingIssue() {
    Fingerprint fp = fingerprint("hash-later");
    PersistResult first = store.persist(sampleEvent(), fp, null);
    IncomingEvent later =
        new IncomingEvent(
            UUID.randomUUID(), 101L, "pk", Instant.parse("2026-05-05T12:05:00Z"), "{}", "ip", "ua");
    store.persist(later, fp, null);

    PersistResult redelivered = store.persist(later, fp, null);

    assertThat(redelivered.newIssue()).isFalse();
    assertThat(redelivered.issueId()).isEqualTo(first.issueId());
    assertThat(occurrenceCount(first.issueId())).isEqualTo(2L);
    assertThat(countEvents()).isEqualTo(2);
  }

  @Test
  void redeliveryOfTheFirstEventStillReportsANewIssue() {
    Fingerprint fp = fingerprint("hash-first");
    IncomingEvent event = sampleEvent();
    store.persist(event, fp, null);

    PersistResult redelivered = store.persist(event, fp, null);

    assertThat(redelivered.newIssue()).isTrue();
    assertThat(redelivered.occurrenceCount()).isEqualTo(1L);
  }

  @Test
  void redeliveryDoesNotReopenAResolvedIssue() throws Exception {
    Fingerprint fp = fingerprint("hash-resolved");
    IncomingEvent event = sampleEvent();
    long issueId = store.persist(event, fp, null).issueId();
    resolveIssue(issueId);

    store.persist(event, fp, null);

    assertThat(issueStatus(issueId)).isEqualTo("resolved");
  }

  @Test
  void redeliveryWithAnotherFingerprintCreatesNoSecondIssue() {
    IncomingEvent event = sampleEvent();
    PersistResult first = store.persist(event, fingerprint("hash-minified"), null);

    PersistResult redelivered = store.persist(event, fingerprint("hash-symbolicated"), null);

    assertThat(redelivered.issueId()).isEqualTo(first.issueId());
    assertThat(countIssues()).isEqualTo(1);
    assertThat(occurrenceCount(first.issueId())).isEqualTo(1L);
  }

  @Test
  void redeliveryOfTheCreatingEventAfterALaterOneStillReportsANewIssue() {
    Fingerprint fp = fingerprint("hash-creator");
    IncomingEvent creator = sampleEvent();
    store.persist(creator, fp, null);
    store.persist(eventAt(101L, UUID.randomUUID(), "2026-05-05T12:05:00Z"), fp, null);

    PersistResult redelivered = store.persist(creator, fp, null);

    assertThat(redelivered.newIssue()).isTrue();
    assertThat(redelivered.occurrenceCount()).isEqualTo(2L);
  }

  @Test
  void anEventIdUsedByAnotherProjectsEventIsRejectedAndStoresNothing() {
    UUID eventId = UUID.randomUUID();
    String receivedAt = "2026-05-05T12:00:00Z";
    store.persist(eventAt(101L, eventId, receivedAt), fingerprint("hash-owner"), null);
    IncomingEvent intruder = eventAt(102L, eventId, receivedAt);

    assertThatThrownBy(() -> store.persist(intruder, fingerprint("hash-intruder"), null))
        .isInstanceOf(EventRejectedException.class)
        .hasMessage("the event id is already used by another event");

    assertThat(countIssues()).isEqualTo(1);
    assertThat(countEvents()).isEqualTo(1);
  }

  @Test
  void payloadTheDatabaseCannotHoldIsRejected() {
    IncomingEvent event =
        new IncomingEvent(
            UUID.randomUUID(), 101L, "pk", Instant.EPOCH, "{\"a\":\"\\u0000\"}", "ip", "ua");

    assertThatThrownBy(() -> store.persist(event, fingerprint("hash-nul"), null))
        .isInstanceOf(EventRejectedException.class);
  }

  @Test
  void differentFingerprintsCreateDistinctIssues() {
    Fingerprint a = fingerprint("hash-a");
    Fingerprint b = fingerprint("hash-b");
    PersistResult ra = store.persist(sampleEvent(), a, null);
    PersistResult rb = store.persist(sampleEvent(), b, null);
    assertThat(ra.issueId()).isNotEqualTo(rb.issueId());
    assertThat(countEvents()).isEqualTo(2);
  }

  @Test
  void issueRowCarriesTitleCulpritAndLevel() {
    Fingerprint fp =
        new Fingerprint(
            "hash-meta", "TypeError: x", "main at app.js:42", Fingerprint.Level.WARNING);
    PersistResult result = store.persist(sampleEvent(), fp, null);

    var meta = issueMeta(result.issueId());
    assertThat(meta.title).isEqualTo("TypeError: x");
    assertThat(meta.culprit).isEqualTo("main at app.js:42");
    assertThat(meta.level).isEqualTo("warning");
  }

  // ── helpers ─────────────────────────────────────────────────────────────

  private static IncomingEvent sampleEvent() {
    return new IncomingEvent(
        UUID.randomUUID(),
        101L,
        "pk",
        Instant.parse("2026-05-05T12:00:00Z"),
        "{\"level\":\"error\"}",
        "127.0.0.1",
        "JUnit");
  }

  private static IncomingEvent eventAt(long projectId, UUID eventId, String receivedAt) {
    return new IncomingEvent(eventId, projectId, "pk", Instant.parse(receivedAt), "{}", "ip", "ua");
  }

  private static Fingerprint fingerprint(String hash) {
    return new Fingerprint(hash, "Title for " + hash, null, Fingerprint.Level.ERROR);
  }

  private void resolveIssue(long issueId) throws Exception {
    try (Connection conn = dataSource.getConnection()) {
      exec(conn, "UPDATE issues SET status = 'resolved' WHERE id = " + issueId);
    }
  }

  private String issueStatus(long issueId) throws Exception {
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT status::text FROM issues WHERE id = ?")) {
      stmt.setLong(1, issueId);
      try (ResultSet rs = stmt.executeQuery()) {
        rs.next();
        return rs.getString(1);
      }
    }
  }

  private long countIssues() {
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT COUNT(*) FROM issues");
        ResultSet rs = stmt.executeQuery()) {
      rs.next();
      return rs.getLong(1);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private long countEvents() {
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt = conn.prepareStatement("SELECT COUNT(*) FROM events");
        ResultSet rs = stmt.executeQuery()) {
      rs.next();
      return rs.getLong(1);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private long occurrenceCount(long issueId) {
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT occurrence_count FROM issues WHERE id = ?")) {
      stmt.setLong(1, issueId);
      try (ResultSet rs = stmt.executeQuery()) {
        rs.next();
        return rs.getLong(1);
      }
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private IssueMeta issueMeta(long issueId) {
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT title, culprit, level::text FROM issues WHERE id = ?")) {
      stmt.setLong(1, issueId);
      try (ResultSet rs = stmt.executeQuery()) {
        rs.next();
        return new IssueMeta(rs.getString(1), rs.getString(2), rs.getString(3));
      }
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private record IssueMeta(String title, String culprit, String level) {}

  private static void seedProject(DataSource ds) throws Exception {
    try (Connection conn = ds.getConnection()) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (101, 1, 'web', 'Web', 'javascript')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (102, 1, 'app', 'App', 'javascript')");
    }
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}

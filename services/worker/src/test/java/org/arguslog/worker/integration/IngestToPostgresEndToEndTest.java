package org.arguslog.worker.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.context.ApplicationContext;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.TransactionOperations;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.arguslog.ingest.adapter.out.auth.PostgresProjectAuthenticator;
import org.arguslog.ingest.adapter.out.quota.AllowAllQuotaEnforcer;
import org.arguslog.ingest.adapter.out.redis.RedisStreamEventPublisher;
import org.arguslog.ingest.application.IngestEventService;
import org.arguslog.ingest.application.IngestEventUseCase;
import org.arguslog.ingest.application.IngestEventUseCase.Command;
import org.arguslog.ingest.application.IngestEventUseCase.Result;
import org.arguslog.worker.event.adapter.in.redis.RedisStreamEventListener;
import org.arguslog.worker.event.adapter.out.fingerprint.PayloadFingerprinter;
import org.arguslog.worker.event.adapter.out.postgres.JdbcEventStore;
import org.arguslog.worker.event.application.ProcessEventService;
import org.arguslog.worker.stream.adapter.in.redis.RedisStreamConsumer;
import org.arguslog.worker.stream.adapter.in.redis.StreamReclaimProperties;
import org.arguslog.worker.stream.adapter.in.redis.StreamSubscription;
import org.arguslog.worker.support.PostgresSupport;
import org.arguslog.worker.symbolication.adapter.out.postgres.JdbcSymbolicationRepository;
import org.arguslog.worker.symbolication.adapter.out.sourcemap.SourceMapJsonParser;
import org.arguslog.worker.symbolication.application.CachingSymbolicator;
import org.arguslog.worker.symbolication.application.port.SourceMapStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * P1 milestone #4 — exercises the full Java ingest → Redis → worker → Postgres chain in a single
 * JVM, against real TimescaleDB and Redis containers. The SDK ↔ ingest HTTP wire format is covered
 * separately (Pact contract tests) so this stays focused on the back-end pipeline.
 */
@Testcontainers
class IngestToPostgresEndToEndTest {

  private static final String STREAM_KEY = "events:incoming";
  private static final String CONSUMER_GROUP = "worker";
  private static final String DSN_PUBLIC = "e2e-public-key";
  private static final long PROJECT_ID = 101L;

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  /**
   * In-memory R2 stand-in keyed by r2_key. Tests seed it before sending the release-tagged event so
   * the symbolicator can resolve the bytes without a real object storage container.
   */
  private static final Map<String, String> SOURCE_MAP_BLOBS = new HashMap<>();

  // Minimal v3 sourcemap mapping (genLine=0, genCol=0) → src/render.js line 11 col 4 name="render".
  // Mirrors the fixture in CachingSymbolicatorTest so the assertions stay consistent.
  private static final String SAMPLE_MAP =
      "{\"version\":3,\"sources\":[\"src/render.js\"],\"names\":[\"render\"],\"mappings\":\"AAUIA\"}";

  private static ApplicationContext context;
  private static RedisClient redisClient;
  private static StatefulRedisConnection<String, String> redis;
  private static RedisStreamConsumer consumer;
  private static IngestEventUseCase ingest;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    seed();
    context = PostgresSupport.context(POSTGRES);
    JdbcOperations jdbc = context.getBean(JdbcOperations.class);
    @SuppressWarnings("unchecked") // the bean is generic in the connection type
    TransactionOperations<Connection> transactions = context.getBean(TransactionOperations.class);
    redisClient =
        RedisClient.create("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
    redis = redisClient.connect();

    // Worker side --------------------------------------------------------
    // Alerts pipeline is exercised in its own tests — wired as a no-op here. The symbolicator
    // is real (CachingSymbolicator + JdbcSymbolicationRepository + an in-memory SourceMapStore),
    // so the release → sourcemap → frame-rewrite path is end-to-end tested. Events without a
    // `release` tag short-circuit inside the symbolicator and pass through unchanged — so the
    // existing pre-symbolicator tests still see identical behaviour.
    ObjectMapper mapper = new ObjectMapper();
    SourceMapStore inMemoryStore = r2Key -> Optional.ofNullable(SOURCE_MAP_BLOBS.get(r2Key));
    CachingSymbolicator symbolicator =
        new CachingSymbolicator(
            new JdbcSymbolicationRepository(jdbc),
            inMemoryStore,
            new SourceMapJsonParser(mapper),
            mapper);
    ProcessEventService process =
        new ProcessEventService(
            new PayloadFingerprinter(mapper),
            new JdbcEventStore(jdbc, transactions),
            persisted -> {},
            symbolicator,
            mapper);
    consumer =
        new RedisStreamConsumer(
            redisClient,
            new StreamSubscription(
                STREAM_KEY, CONSUMER_GROUP, "e2e-worker", 50, Duration.ofMillis(200)),
            new RedisStreamEventListener(process),
            new StreamReclaimProperties(null, null, 0));
    consumer.start();

    // Ingest side --------------------------------------------------------
    ingest =
        new IngestEventService(
            new PostgresProjectAuthenticator(jdbc),
            new AllowAllQuotaEnforcer(),
            new RedisStreamEventPublisher(() -> redis, STREAM_KEY),
            Clock.systemUTC());
  }

  @AfterAll
  static void stop() {
    if (consumer != null) {
      consumer.requestStop();
      consumer.awaitStop(Duration.ofSeconds(5));
    }
    if (redis != null) redis.close();
    if (redisClient != null) redisClient.shutdown();
    if (context != null) context.close();
  }

  @AfterEach
  void cleanRows() throws Exception {
    try (Connection conn = connect()) {
      // CASCADE picks up source_map_artifacts via the FK on release_id, but releases needs an
      // explicit reset so the next test starts with no symbolication artifacts on disk OR in
      // the in-memory R2 stand-in.
      exec(conn, "TRUNCATE events, issues, releases RESTART IDENTITY CASCADE");
    }
    SOURCE_MAP_BLOBS.clear();
  }

  @Test
  void typeErrorEventLandsInPostgresWithMatchingIssue() {
    String payload =
        """
        {"level":"error","exception":{"values":[
          {"type":"TypeError","value":"x is undefined",
           "stacktrace":{"frames":[{"filename":"app.js","function":"render","lineno":42}]}}
        ]}}
        """;

    Result result =
        ingest.ingest(new Command(PROJECT_ID, DSN_PUBLIC, payload, "127.0.0.1", "junit"));
    assertThat(result).isInstanceOf(Result.Accepted.class);

    await()
        .atMost(Duration.ofSeconds(10))
        .pollInterval(Duration.ofMillis(100))
        .untilAsserted(() -> assertThat(countEvents()).isEqualTo(1L));

    EventRow row = lastEventRow();
    assertThat(row.projectId).isEqualTo(PROJECT_ID);
    assertThat(row.payload).contains("TypeError").contains("x is undefined");

    IssueRow issue = issueFor(row.issueId);
    assertThat(issue.title).startsWith("TypeError");
    assertThat(issue.culprit).isEqualTo("render at app.js:42");
    assertThat(issue.occurrenceCount).isEqualTo(1L);
    assertThat(issue.level).isEqualTo("error");
  }

  @Test
  void twoEventsWithSameSignatureLandUnderTheSameIssue() {
    String payload =
        """
        {"level":"warning","exception":{"values":[
          {"type":"NetworkError","value":"timeout"}
        ]}}
        """;

    ingest.ingest(new Command(PROJECT_ID, DSN_PUBLIC, payload, "127.0.0.1", "junit"));
    ingest.ingest(new Command(PROJECT_ID, DSN_PUBLIC, payload, "127.0.0.1", "junit"));

    await()
        .atMost(Duration.ofSeconds(10))
        .pollInterval(Duration.ofMillis(100))
        .untilAsserted(() -> assertThat(countEvents()).isEqualTo(2L));

    assertThat(countIssues()).isEqualTo(1L);
  }

  @Test
  void releaseTaggedEventGetsSymbolicatedByMatchingSourceMap() throws Exception {
    // Seed: a release on the test project + a source_map_artifacts row pointing at an r2 key
    // that the in-memory SourceMapStore knows about. Mirrors what the CLI's
    // `arguslog releases new` + `arguslog sourcemaps upload` flow lands in production.
    String releaseVersion = "e2e-1.0.0";
    String r2Key = "e2e/dist-app.js.map";
    SOURCE_MAP_BLOBS.put(r2Key, SAMPLE_MAP);
    try (Connection conn = connect()) {
      long releaseId;
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO releases (project_id, version) VALUES (?, ?) RETURNING id")) {
        stmt.setLong(1, PROJECT_ID);
        stmt.setString(2, releaseVersion);
        try (ResultSet rs = stmt.executeQuery()) {
          rs.next();
          releaseId = rs.getLong(1);
        }
      }
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO source_map_artifacts (release_id, r2_key, original_path, sha256, size_bytes)"
                  + " VALUES (?, ?, ?, ?, ?)")) {
        stmt.setLong(1, releaseId);
        stmt.setString(2, r2Key);
        stmt.setString(3, "dist/app.js");
        stmt.setString(4, "fake-sha256");
        stmt.setLong(5, SAMPLE_MAP.length());
        stmt.execute();
      }
    }

    // Frame at gen (line 1, col 0) — the sourcemap maps that to (src/render.js, line 11, col 4,
    // name="render"). The release tag is what the symbolicator keys off.
    String payload =
        "{\"release\":\""
            + releaseVersion
            + "\",\"level\":\"error\",\"exception\":{\"values\":["
            + "{\"type\":\"TypeError\",\"value\":\"boom\","
            + "\"stacktrace\":{\"frames\":["
            + "{\"filename\":\"dist/app.js\",\"lineno\":1,\"colno\":0}"
            + "]}}]}}";

    Result result =
        ingest.ingest(new Command(PROJECT_ID, DSN_PUBLIC, payload, "127.0.0.1", "junit"));
    assertThat(result).isInstanceOf(Result.Accepted.class);

    await()
        .atMost(Duration.ofSeconds(10))
        .pollInterval(Duration.ofMillis(100))
        .untilAsserted(() -> assertThat(countEvents()).isEqualTo(1L));

    // Stored payload should now carry the decoded coordinates alongside the originals (the
    // dashboard's
    // "raw" toggle reads the originals, the default view reads originalFilename/Lineno).
    EventRow row = lastEventRow();
    JsonNode persisted = new ObjectMapper().readTree(row.payload);
    JsonNode frame =
        persisted.path("exception").path("values").get(0).path("stacktrace").path("frames").get(0);
    assertThat(frame.path("originalFilename").asString()).isEqualTo("src/render.js");
    assertThat(frame.path("originalLineno").asInt()).isEqualTo(11);
    assertThat(frame.path("originalColno").asInt()).isEqualTo(4);
    assertThat(frame.path("originalFunction").asString()).isEqualTo("render");
    // Originals preserved for the raw-toggle view.
    assertThat(frame.path("filename").asString()).isEqualTo("dist/app.js");
    assertThat(frame.path("lineno").asInt()).isEqualTo(1);

    // Attribution: the issue's first_seen_release_id should point at the release row we seeded.
    // The worker resolves it via the in-SQL sub-select inside the INSERT path.
    assertThat(firstSeenReleaseId(row.issueId)).isNotNull();
  }

  @Test
  void firstSeenReleaseIsImmutableOnRepeatedEvents() throws Exception {
    String firstRelease = "e2e-1.0.0";
    String secondRelease = "e2e-1.0.1";
    try (Connection conn = connect()) {
      for (String version : new String[] {firstRelease, secondRelease}) {
        try (PreparedStatement stmt =
            conn.prepareStatement("INSERT INTO releases (project_id, version) VALUES (?, ?)")) {
          stmt.setLong(1, PROJECT_ID);
          stmt.setString(2, version);
          stmt.execute();
        }
      }
    }

    java.util.function.Function<String, String> payloadFor =
        version ->
            "{\"release\":\""
                + version
                + "\",\"level\":\"error\",\"exception\":{\"values\":["
                + "{\"type\":\"BoomError\",\"value\":\"x\"}]}}";

    ingest.ingest(
        new Command(PROJECT_ID, DSN_PUBLIC, payloadFor.apply(firstRelease), "127.0.0.1", "junit"));
    await()
        .atMost(Duration.ofSeconds(10))
        .pollInterval(Duration.ofMillis(100))
        .untilAsserted(() -> assertThat(countEvents()).isEqualTo(1L));
    Long releaseIdAfterFirst = firstSeenReleaseId(lastEventRow().issueId);
    assertThat(releaseIdAfterFirst).isNotNull();

    ingest.ingest(
        new Command(PROJECT_ID, DSN_PUBLIC, payloadFor.apply(secondRelease), "127.0.0.1", "junit"));
    await()
        .atMost(Duration.ofSeconds(10))
        .pollInterval(Duration.ofMillis(100))
        .untilAsserted(() -> assertThat(countEvents()).isEqualTo(2L));

    // first_seen_release_id must NOT change — the second event hits the existing issue row and
    // the UPDATE path leaves first_seen_release_id untouched.
    assertThat(firstSeenReleaseId(lastEventRow().issueId)).isEqualTo(releaseIdAfterFirst);
  }

  private static Long firstSeenReleaseId(long issueId) {
    try (Connection conn = connect();
        PreparedStatement stmt =
            conn.prepareStatement("SELECT first_seen_release_id FROM issues WHERE id = ?")) {
      stmt.setLong(1, issueId);
      try (ResultSet rs = stmt.executeQuery()) {
        rs.next();
        long v = rs.getLong(1);
        return rs.wasNull() ? null : v;
      }
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  // ── helpers ─────────────────────────────────────────────────────────────

  private static long countEvents() {
    return queryLong("SELECT COUNT(*) FROM events");
  }

  private static long countIssues() {
    return queryLong("SELECT COUNT(*) FROM issues");
  }

  private static long queryLong(String sql) {
    try (Connection conn = connect();
        PreparedStatement stmt = conn.prepareStatement(sql);
        ResultSet rs = stmt.executeQuery()) {
      rs.next();
      return rs.getLong(1);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private static EventRow lastEventRow() {
    String sql =
        "SELECT issue_id, project_id, payload::text FROM events ORDER BY received_at DESC LIMIT 1";
    try (Connection conn = connect();
        PreparedStatement stmt = conn.prepareStatement(sql);
        ResultSet rs = stmt.executeQuery()) {
      rs.next();
      return new EventRow(rs.getLong(1), rs.getLong(2), rs.getString(3));
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private static IssueRow issueFor(long issueId) {
    String sql = "SELECT title, culprit, level::text, occurrence_count FROM issues WHERE id = ?";
    try (Connection conn = connect();
        PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.setLong(1, issueId);
      try (ResultSet rs = stmt.executeQuery()) {
        rs.next();
        return new IssueRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4));
      }
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private record EventRow(long issueId, long projectId, String payload) {}

  private record IssueRow(String title, String culprit, String level, long occurrenceCount) {}

  private static void seed() throws Exception {
    try (Connection conn = connect()) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES ("
              + PROJECT_ID
              + ", 1, 'web', 'Web', 'javascript')");
      try (PreparedStatement stmt =
          conn.prepareStatement(
              "INSERT INTO project_keys (project_id, dsn_public, dsn_secret_hash, active) VALUES (?, ?, NULL, TRUE)")) {
        stmt.setLong(1, PROJECT_ID);
        stmt.setString(2, DSN_PUBLIC);
        stmt.execute();
      }
    }
  }

  private static Connection connect() throws SQLException {
    return DriverManager.getConnection(
        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}

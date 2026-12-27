package org.arguslog.ingest.contract;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.test.annotation.MockBean;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import jakarta.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import org.arguslog.ingest.adapter.out.redis.RedisStreamEventPublisher;
import org.arguslog.ingest.application.port.EventStreamPublisher;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Provider-side Pact verification: replays every interaction recorded by sdk-browser's pact test
 * (pacts/arguslog-sdk-browser-arguslog-ingest.json) against the real ingest HTTP layer running on a
 * random port, with TimescaleDB behind it. EventStreamPublisher is mocked because the contract is
 * about the SDK ↔ ingest wire format, not what ingest does with Redis afterwards (that is covered
 * by IngestToPostgresEndToEndTest in the worker module).
 */
@Provider("arguslog-ingest")
@PactFolder("../../pacts")
@MicronautTest(transactional = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IngestProviderPactTest implements TestPropertyProvider {

  private static final DockerImageName TIMESCALE_IMAGE =
      DockerImageName.parse("timescale/timescaledb:latest-pg16")
          .asCompatibleSubstituteFor("postgres");

  static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(TIMESCALE_IMAGE)
          .withDatabaseName("arguslog")
          .withUsername("arguslog")
          .withPassword("arguslog");

  @Override
  public Map<String, String> getProperties() {
    POSTGRES.start();
    return Map.of(
        "micronaut.server.port", "-1",
        "datasources.default.url", POSTGRES.getJdbcUrl(),
        "datasources.default.username", POSTGRES.getUsername(),
        "datasources.default.password", POSTGRES.getPassword());
  }

  @AfterAll
  static void stopDatabase() {
    POSTGRES.stop();
  }

  @MockBean(RedisStreamEventPublisher.class)
  EventStreamPublisher eventStreamPublisher() {
    return Mockito.mock(EventStreamPublisher.class);
  }

  @Inject EmbeddedServer server;

  private static volatile boolean migrated = false;

  @BeforeEach
  void prepareTarget(PactVerificationContext context) throws Exception {
    if (!migrated) {
      synchronized (IngestProviderPactTest.class) {
        if (!migrated) {
          // The injected DataSource only hands out connections inside a Micronaut Data scope.
          Flyway.configure()
              .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
              .locations(resolveMigrationsLocation())
              .load()
              .migrate();
          seed();
          migrated = true;
        }
      }
    }
    context.setTarget(new HttpTestTarget("localhost", server.getPort()));
  }

  @TestTemplate
  @ExtendWith(PactVerificationInvocationContextProvider.class)
  void replayConsumerInteractions(PactVerificationContext context) {
    context.verifyInteraction();
  }

  private static String resolveMigrationsLocation() {
    List<Path> candidates =
        List.of(
            Path.of("../api/src/main/resources/db/migration"),
            Path.of("services/api/src/main/resources/db/migration"));
    return candidates.stream()
        .map(Path::toAbsolutePath)
        .filter(Files::isDirectory)
        .findFirst()
        .map(p -> "filesystem:" + p)
        .orElseThrow(() -> new IllegalStateException("Cannot locate api migrations"));
  }

  private static void seed() throws Exception {
    try (Connection conn =
        DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (101, 1, 'web', 'Web', 'javascript')");
      exec(
          conn,
          "INSERT INTO project_keys (project_id, dsn_public, dsn_secret_hash, active) VALUES (101, 'public-key-active', NULL, TRUE)");
    }
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}

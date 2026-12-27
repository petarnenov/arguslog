package org.arguslog.ingest.characterisation.support;

import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.api.StatefulRedisConnection;
import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** A running ingest with its own PostgreSQL and Redis. */
public final class IngestService implements AutoCloseable {

  private final PostgreSQLContainer postgres =
      new PostgreSQLContainer(
              DockerImageName.parse("timescale/timescaledb:latest-pg16")
                  .asCompatibleSubstituteFor("postgres"))
          .withDatabaseName("arguslog")
          .withUsername("arguslog")
          .withPassword("arguslog");
  private final GenericContainer<?> redisServer =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
  private final ServiceLauncher launcher = new MicronautIngestLauncher();
  private final Database database;
  private final RedisClient redisClient;
  private final StatefulRedisConnection<String, String> redis;
  private final URI baseUrl;

  private IngestService(Map<String, String> overrides) {
    postgres.start();
    redisServer.start();
    database = new Database(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    migrate();
    String redisUrl = "redis://" + redisServer.getHost() + ":" + redisServer.getMappedPort(6379);
    redisClient = RedisClient.create(redisUrl);
    redis = redisClient.connect();
    Map<String, String> settings =
        new HashMap<>(
            Map.of(
                "PORT",
                "0",
                "DATABASE_URL",
                database.url(),
                "DATABASE_USER",
                database.user(),
                "DATABASE_PASSWORD",
                database.password(),
                "REDIS_URL",
                redisUrl,
                "ARGUSLOG_DSN",
                ""));
    settings.putAll(overrides);
    baseUrl = launcher.start(settings);
  }

  public static IngestService start() {
    return new IngestService(Map.of());
  }

  /** A service whose settings differ, for example one that points at an unreachable dependency. */
  public static IngestService start(Map<String, String> overrides) {
    return new IngestService(overrides);
  }

  public Database database() {
    return database;
  }

  public Http http() {
    return Http.to(baseUrl);
  }

  /** Every entry of the incoming events stream, oldest first. */
  public List<StreamMessage<String, String>> publishedEvents() {
    return redis.sync().xrange("events:incoming", Range.unbounded());
  }

  @Override
  public void close() {
    launcher.close();
    redis.close();
    redisClient.shutdown();
    redisServer.stop();
    postgres.stop();
  }

  private void migrate() {
    Path migrations = Path.of("../api/src/main/resources/db/migration").toAbsolutePath();
    Flyway.configure()
        .dataSource(database.url(), database.user(), database.password())
        .locations("filesystem:" + migrations)
        .load()
        .migrate();
  }
}

package org.arguslog.worker.characterisation.support;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** A worker with its own PostgreSQL and Redis. */
public final class WorkerService implements AutoCloseable {

  public static final String CONSUMER_NAME = "characterisation-worker";
  public static final String DASHBOARD_URL = "https://dashboard.example.test";

  private final PostgreSQLContainer postgres =
      new PostgreSQLContainer(
              DockerImageName.parse("timescale/timescaledb:latest-pg16")
                  .asCompatibleSubstituteFor("postgres"))
          .withDatabaseName("arguslog")
          .withUsername("arguslog")
          .withPassword("arguslog");
  private final GenericContainer<?> redisServer =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
  private final WorkerLauncher launcher = new MicronautWorkerLauncher();
  private final String secretKey = randomKey();
  private final Database database;
  private final Streams streams;
  private final Map<String, String> settings;

  private WorkerService() {
    postgres.start();
    redisServer.start();
    database = new Database(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    migrate();
    String redisUrl = "redis://" + redisServer.getHost() + ":" + redisServer.getMappedPort(6379);
    streams = new Streams(redisUrl);
    settings =
        Map.of(
            "DATABASE_URL",
            database.url(),
            "DATABASE_USER",
            database.user(),
            "DATABASE_PASSWORD",
            database.password(),
            "REDIS_URL",
            redisUrl,
            "HOSTNAME",
            CONSUMER_NAME,
            "ARGUSLOG_ALERTS_SECRET_KEY",
            secretKey,
            "ALERTS_DASHBOARD_BASE_URL",
            DASHBOARD_URL,
            "ARGUSLOG_DSN",
            "");
  }

  /** Containers are up and the schema is applied; the worker itself is not yet running. */
  public static WorkerService prepare() {
    return new WorkerService();
  }

  public static WorkerService start() {
    WorkerService worker = prepare();
    worker.startWorker();
    return worker;
  }

  public void startWorker() {
    launcher.start(settings);
  }

  /** Starts with some settings replaced or added, for instance as another replica. */
  public void startWorker(Map<String, String> overrides) {
    Map<String, String> replaced = new HashMap<>(settings);
    replaced.putAll(overrides);
    launcher.start(replaced);
  }

  /** The environment variables the worker is started with. */
  public Map<String, String> settings() {
    return settings;
  }

  public void stopWorker() {
    launcher.close();
  }

  public Database database() {
    return database;
  }

  public Streams streams() {
    return streams;
  }

  /** The key alert destination configs are encrypted with. */
  public String secretKey() {
    return secretKey;
  }

  @Override
  public void close() {
    launcher.close();
    streams.close();
    redisServer.stop();
    postgres.stop();
  }

  private static String randomKey() {
    byte[] key = new byte[32];
    new SecureRandom().nextBytes(key);
    return Base64.getEncoder().encodeToString(key);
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

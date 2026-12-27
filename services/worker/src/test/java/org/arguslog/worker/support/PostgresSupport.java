package org.arguslog.worker.support;

import io.micronaut.context.ApplicationContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** The migrated database and the worker context that the JDBC adapter tests work against. */
public final class PostgresSupport {

  private PostgresSupport() {}

  public static PostgreSQLContainer container() {
    return new PostgreSQLContainer(
            DockerImageName.parse("timescale/timescaledb:latest-pg16")
                .asCompatibleSubstituteFor("postgres"))
        .withDatabaseName("arguslog")
        .withUsername("arguslog")
        .withPassword("arguslog");
  }

  /** Applies api's migrations, which own the schema. */
  public static void migrate(PostgreSQLContainer postgres) {
    Path migrations = Path.of("../api/src/main/resources/db/migration").toAbsolutePath();
    if (!Files.isDirectory(migrations)) {
      throw new IllegalStateException("Cannot locate api migrations");
    }
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .locations("filesystem:" + migrations)
        .load()
        .migrate();
  }

  /** A worker context with the database beans and no stream consumers. */
  public static ApplicationContext context(PostgreSQLContainer postgres) {
    return WorkerContexts.builder(
            Map.of(
                "DATABASE_URL", postgres.getJdbcUrl(),
                "DATABASE_USER", postgres.getUsername(),
                "DATABASE_PASSWORD", postgres.getPassword(),
                "ARGUSLOG_WORKER_STREAM_ENABLED", "false",
                "ARGUSLOG_WORKER_ALERTS_STREAM_ENABLED", "false"))
        .start();
  }
}

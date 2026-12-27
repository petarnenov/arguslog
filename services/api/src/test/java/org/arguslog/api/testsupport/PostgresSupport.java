package org.arguslog.api.testsupport;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.env.PropertySource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.function.LongSupplier;
import org.arguslog.api.characterisation.support.MicronautApiLauncher;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.flywaydb.core.Flyway;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * A migrated TimescaleDB and the api's own bean context on top of it, so that repository tests run
 * with the production transaction interceptors and organization scope.
 */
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

  public static void migrate(PostgreSQLContainer postgres) {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .locations("classpath:db/migration")
        .load()
        .migrate();
  }

  public static ApplicationContext context(PostgreSQLContainer postgres) {
    return context(postgres, Map.of());
  }

  /** The overrides are property names, and they win over the container's connection settings. */
  public static ApplicationContext context(
      PostgreSQLContainer postgres, Map<String, Object> overrides) {
    Map<String, String> environment =
        Map.of(
            "DATABASE_URL", postgres.getJdbcUrl(),
            "DATABASE_USER", postgres.getUsername(),
            "DATABASE_PASSWORD", postgres.getPassword(),
            "ARGUSLOG_DSN", "");
    return ApplicationContext.builder()
        .propertySources(
            MicronautApiLauncher.environmentVariables(environment),
            PropertySource.of("repository-test", overrides, Integer.MAX_VALUE - 1))
        .start();
  }

  /** A connection of the database owner, for seeding and for looking behind the repositories. */
  public static Connection connect(PostgreSQLContainer postgres) throws SQLException {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }

  public static void execute(PostgreSQLContainer postgres, String... statements)
      throws SQLException {
    try (Connection connection = connect(postgres);
        Statement statement = connection.createStatement()) {
      for (String sql : statements) {
        statement.execute(sql);
      }
    }
  }

  /** The first column of the first row, or null. */
  public static String value(PostgreSQLContainer postgres, String sql) throws SQLException {
    try (Connection connection = connect(postgres);
        Statement statement = connection.createStatement();
        var rows = statement.executeQuery(sql)) {
      return rows.next() ? rows.getString(1) : null;
    }
  }

  /** Every call of the returned port runs in the organization the supplier names at that moment. */
  public static <T> T inOrganization(
      ApplicationContext context, Class<T> port, T repository, LongSupplier organizationId) {
    CurrentOrganization organization = context.getBean(CurrentOrganization.class);
    return port.cast(
        Proxy.newProxyInstance(
            port.getClassLoader(),
            new Class<?>[] {port},
            (proxy, method, arguments) ->
                organization.runAs(
                    organizationId.getAsLong(),
                    () -> {
                      try {
                        return method.invoke(repository, arguments);
                      } catch (InvocationTargetException e) {
                        throw PostgresSupport.<RuntimeException>sneaky(e.getCause());
                      } catch (IllegalAccessException e) {
                        throw new IllegalStateException(e);
                      }
                    })));
  }

  /** The SQL state of the database error behind a failed call, or null. */
  public static String sqlState(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException error) {
        return error.getSQLState();
      }
    }
    return null;
  }

  @SuppressWarnings("unchecked")
  private static <E extends Throwable> E sneaky(Throwable failure) throws E {
    throw (E) failure;
  }
}

package org.arguslog.ingest.adapter.out;

import io.micronaut.context.ApplicationContext;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import java.util.Map;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The data access beans of the service, so adapters run over the same JDBC layer as in the app. */
public record JdbcContext(ApplicationContext context) implements AutoCloseable {

  public static JdbcContext start(PostgreSQLContainer database) {
    return new JdbcContext(
        ApplicationContext.run(
            Map.of(
                "datasources.default.url", database.getJdbcUrl(),
                "datasources.default.username", database.getUsername(),
                "datasources.default.password", database.getPassword())));
  }

  public JdbcOperations operations() {
    return context.getBean(JdbcOperations.class);
  }

  @Override
  public void close() {
    context.close();
  }
}

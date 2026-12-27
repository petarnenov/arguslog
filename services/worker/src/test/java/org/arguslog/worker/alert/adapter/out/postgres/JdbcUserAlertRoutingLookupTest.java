package org.arguslog.worker.alert.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import org.arguslog.worker.alert.application.port.UserAlertRoutingLookup;
import org.arguslog.worker.alert.application.port.UserAlertRoutingLookup.Mode;
import org.arguslog.worker.alert.application.port.UserAlertRoutingLookup.OverrideRow;
import org.arguslog.worker.support.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcUserAlertRoutingLookupTest {

  private static final UUID ASSIGNEE = UUID.randomUUID();
  private static final UUID COLLEAGUE = UUID.randomUUID();

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static UserAlertRoutingLookup lookup;

  @BeforeAll
  static void boot() {
    PostgresSupport.migrate(POSTGRES);
    context = PostgresSupport.context(POSTGRES);
    lookup = context.getBean(JdbcUserAlertRoutingLookup.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) context.close();
  }

  @BeforeEach
  void seed() throws SQLException {
    execute("TRUNCATE organizations, users CASCADE");
    execute(
        "INSERT INTO organizations (id, slug, name) VALUES (1, 'one', 'One'), (2, 'two', 'Two')");
    execute(
        "INSERT INTO projects (id, org_id, slug, name, platform)"
            + " VALUES (11, 1, 'a', 'A', 'java'), (12, 1, 'b', 'B', 'java')");
    execute(
        "INSERT INTO users (id, email) VALUES (?, 'assignee@example.test'),"
            + " (?, 'colleague@example.test')",
        ASSIGNEE,
        COLLEAGUE);
    execute(
        "INSERT INTO alert_destinations (id, org_id, kind, name, config_encrypted)"
            + " SELECT n, CASE WHEN n = 6 THEN 2 ELSE 1 END, 'slack', 'd' || n, ''::bytea"
            + " FROM generate_series(1, 6) AS n");
  }

  @Test
  void returnsTheOrgWideAndTheProjectOverridesOfTheAssigneeOnly() throws SQLException {
    override(1, ASSIGNEE, null, 1, "additive");
    override(1, ASSIGNEE, 11L, 2, "replace");
    override(1, ASSIGNEE, 12L, 3, "additive");
    override(1, COLLEAGUE, 11L, 4, "additive");
    override(2, ASSIGNEE, null, 6, "additive");

    assertThat(lookup.findOverridesForAssignee(1, ASSIGNEE, 11))
        .containsExactlyInAnyOrder(
            new OverrideRow(1, Mode.ADDITIVE), new OverrideRow(2, Mode.REPLACE));
  }

  @Test
  void anAssigneeWithoutOverridesGetsNone() {
    assertThat(lookup.findOverridesForAssignee(1, ASSIGNEE, 11)).isEmpty();
  }

  private static void override(
      long orgId, UUID userId, Long projectId, long destinationId, String mode)
      throws SQLException {
    execute(
        "INSERT INTO user_alert_routing_overrides"
            + " (org_id, user_id, project_id, destination_id, mode) VALUES (?, ?, ?, ?, ?)",
        orgId,
        userId,
        projectId,
        destinationId,
        mode);
  }

  private static void execute(String sql, Object... arguments) throws SQLException {
    try (Connection connection =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < arguments.length; i++) {
        statement.setObject(i + 1, arguments[i]);
      }
      statement.execute();
    }
  }
}

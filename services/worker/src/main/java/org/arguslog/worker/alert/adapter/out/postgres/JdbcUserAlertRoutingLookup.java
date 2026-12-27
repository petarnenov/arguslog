package org.arguslog.worker.alert.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.arguslog.worker.alert.application.port.UserAlertRoutingLookup;

/**
 * Single round-trip lookup of an assignee's routing overrides. Worker has no RLS context, so we
 * filter by {@code org_id} explicitly (same posture as JdbcAlertDestinationRepository on the worker
 * side).
 */
@Singleton
public class JdbcUserAlertRoutingLookup implements UserAlertRoutingLookup {

  private static final String SELECT_SQL =
      """
      SELECT destination_id, mode
        FROM user_alert_routing_overrides
       WHERE org_id = ?
         AND user_id = ?
         AND (project_id = ? OR project_id IS NULL)
      """;

  private final JdbcOperations jdbc;

  public JdbcUserAlertRoutingLookup(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<OverrideRow> findOverridesForAssignee(long orgId, UUID userId, long projectId) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_SQL)) {
            statement.setLong(1, orgId);
            statement.setObject(2, userId);
            statement.setLong(3, projectId);
            try (ResultSet rows = statement.executeQuery()) {
              List<OverrideRow> overrides = new ArrayList<>();
              while (rows.next()) {
                overrides.add(
                    new OverrideRow(
                        rows.getLong("destination_id"), Mode.fromString(rows.getString("mode"))));
              }
              return overrides;
            }
          }
        });
  }
}

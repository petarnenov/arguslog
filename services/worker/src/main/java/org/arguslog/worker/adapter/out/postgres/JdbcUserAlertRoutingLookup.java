package org.arguslog.worker.adapter.out.postgres;

import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.arguslog.worker.application.port.UserAlertRoutingLookup;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Single round-trip lookup of an assignee's routing overrides. Worker has no RLS context, so we
 * filter by {@code org_id} explicitly (same posture as JdbcAlertDestinationRepository on the worker
 * side).
 */
@Component
public class JdbcUserAlertRoutingLookup implements UserAlertRoutingLookup {

  private static final String SELECT_SQL =
      """
      SELECT destination_id, mode
        FROM user_alert_routing_overrides
       WHERE org_id = ?
         AND user_id = ?
         AND (project_id = ? OR project_id IS NULL)
      """;

  private final JdbcTemplate jdbc;

  public JdbcUserAlertRoutingLookup(DataSource dataSource) {
    this.jdbc = new JdbcTemplate(dataSource);
  }

  @Override
  public List<OverrideRow> findOverridesForAssignee(long orgId, UUID userId, long projectId) {
    return jdbc.query(
        SELECT_SQL,
        (rs, rowNum) ->
            new OverrideRow(rs.getLong("destination_id"), Mode.fromString(rs.getString("mode"))),
        orgId,
        userId,
        projectId);
  }
}

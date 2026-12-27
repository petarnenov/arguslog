package org.arguslog.worker.alert.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.worker.alert.application.port.AlertContextResolver;
import org.arguslog.worker.event.domain.PersistedEvent;

/**
 * Single round-trip lookup: given an event, fetch the org id+slug, project slug, issue title and
 * (optional) assignee user id in one shot. The dispatcher needs all five to render + route an
 * actionable message; we'd rather pay one join than four queries per fired rule.
 */
@Singleton
public class JdbcAlertContextResolver implements AlertContextResolver {

  private static final String SELECT_SQL =
      """
      SELECT o.id  AS org_id,
             o.slug AS org_slug,
             p.slug AS project_slug,
             i.title AS issue_title,
             i.assignee_user_id AS assignee_user_id
        FROM issues i
        JOIN projects p ON p.id = i.project_id
        JOIN organizations o ON o.id = p.org_id
       WHERE i.id = ? AND p.id = ?
      """;

  private final JdbcOperations jdbc;

  public JdbcAlertContextResolver(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Resolved> resolve(PersistedEvent event) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_SQL)) {
            statement.setLong(1, event.issueId());
            statement.setLong(2, event.projectId());
            try (ResultSet rows = statement.executeQuery()) {
              if (!rows.next()) {
                return Optional.empty();
              }
              return Optional.of(
                  new Resolved(
                      rows.getLong("org_id"),
                      rows.getString("org_slug"),
                      rows.getString("project_slug"),
                      rows.getString("issue_title"),
                      (UUID) rows.getObject("assignee_user_id")));
            }
          }
        });
  }
}

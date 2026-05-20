package org.arguslog.worker.adapter.out.postgres;

import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.arguslog.worker.application.port.AlertContextResolver;
import org.arguslog.worker.domain.PersistedEvent;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Single round-trip lookup: given an event, fetch the org id+slug, project slug, issue title and
 * (optional) assignee user id in one shot. The dispatcher needs all five to render + route an
 * actionable message; we'd rather pay one join than four queries per fired rule.
 */
@Component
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

  private final JdbcTemplate jdbc;

  public JdbcAlertContextResolver(DataSource dataSource) {
    this.jdbc = new JdbcTemplate(dataSource);
  }

  @Override
  public Optional<Resolved> resolve(PersistedEvent event) {
    try {
      Resolved row =
          jdbc.queryForObject(
              SELECT_SQL,
              (rs, rowNum) ->
                  new Resolved(
                      rs.getLong("org_id"),
                      rs.getString("org_slug"),
                      rs.getString("project_slug"),
                      rs.getString("issue_title"),
                      (UUID) rs.getObject("assignee_user_id")),
              event.issueId(),
              event.projectId());
      return Optional.ofNullable(row);
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }
}

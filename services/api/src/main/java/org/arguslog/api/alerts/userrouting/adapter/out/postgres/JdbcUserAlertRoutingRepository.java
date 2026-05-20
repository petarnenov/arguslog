package org.arguslog.api.alerts.userrouting.adapter.out.postgres;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.arguslog.api.alerts.userrouting.application.port.UserAlertRoutingRepository;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;
import org.arguslog.api.security.OrgContext;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

@Component
public class JdbcUserAlertRoutingRepository implements UserAlertRoutingRepository {

  private static final String SELECT_COLS =
      "id, org_id, user_id, project_id, destination_id, mode, created_at";

  private final JdbcTemplate jdbc;
  private final RowMapper<UserAlertRoutingOverride> rowMapper = this::mapRow;

  public JdbcUserAlertRoutingRepository(DataSource dataSource) {
    this.jdbc = new JdbcTemplate(dataSource);
  }

  @Override
  public List<UserAlertRoutingOverride> listForUser(long orgId, UUID userId) {
    pinOrgContextForRls();
    return jdbc.query(
        "SELECT "
            + SELECT_COLS
            + " FROM user_alert_routing_overrides"
            + " WHERE org_id = ? AND user_id = ?"
            + " ORDER BY created_at DESC, id DESC",
        rowMapper,
        orgId,
        userId);
  }

  @Override
  public Optional<UserAlertRoutingOverride> find(long orgId, UUID userId, long id) {
    pinOrgContextForRls();
    try {
      return Optional.ofNullable(
          jdbc.queryForObject(
              "SELECT "
                  + SELECT_COLS
                  + " FROM user_alert_routing_overrides"
                  + " WHERE org_id = ? AND user_id = ? AND id = ?",
              rowMapper,
              orgId,
              userId,
              id));
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }

  @Override
  public UserAlertRoutingOverride upsert(
      long orgId, UUID userId, Long projectId, long destinationId, Mode mode) {
    pinOrgContextForRls();
    // UNIQUE (org_id, user_id, project_id, destination_id) is NULLS NOT DISTINCT so the conflict
    // target works for both project-scoped and org-wide (project_id IS NULL). On re-upsert we
    // refresh the mode but keep created_at — so flipping additive ↔ replace doesn't reorder the
    // row in the "newest-first" list.
    UserAlertRoutingOverride row =
        jdbc.query(
            con -> {
              var ps =
                  con.prepareStatement(
                      "INSERT INTO user_alert_routing_overrides"
                          + " (org_id, user_id, project_id, destination_id, mode)"
                          + " VALUES (?, ?, ?, ?, ?)"
                          + " ON CONFLICT (org_id, user_id, project_id, destination_id) DO UPDATE"
                          + "    SET mode = EXCLUDED.mode"
                          + " RETURNING "
                          + SELECT_COLS);
              ps.setLong(1, orgId);
              ps.setObject(2, userId);
              if (projectId == null) ps.setNull(3, Types.BIGINT);
              else ps.setLong(3, projectId);
              ps.setLong(4, destinationId);
              ps.setString(5, mode.dbValue());
              return ps;
            },
            rs -> rs.next() ? mapRow(rs, 0) : null);
    if (row == null) {
      throw new IllegalStateException("UPSERT returned no row");
    }
    return row;
  }

  @Override
  public Optional<UserAlertRoutingOverride> update(
      long orgId, UUID userId, long id, Long projectId, long destinationId, Mode mode) {
    pinOrgContextForRls();
    try {
      UserAlertRoutingOverride updated =
          jdbc.query(
              con -> {
                var ps =
                    con.prepareStatement(
                        "UPDATE user_alert_routing_overrides"
                            + "    SET project_id = ?, destination_id = ?, mode = ?"
                            + "  WHERE org_id = ? AND user_id = ? AND id = ?"
                            + " RETURNING "
                            + SELECT_COLS);
                if (projectId == null) ps.setNull(1, Types.BIGINT);
                else ps.setLong(1, projectId);
                ps.setLong(2, destinationId);
                ps.setString(3, mode.dbValue());
                ps.setLong(4, orgId);
                ps.setObject(5, userId);
                ps.setLong(6, id);
                return ps;
              },
              rs -> rs.next() ? mapRow(rs, 0) : null);
      return Optional.ofNullable(updated);
    } catch (org.springframework.dao.DuplicateKeyException e) {
      // Caller already has a row with the same (project, destination) tuple — the UNIQUE NULLS
      // NOT DISTINCT index trips. Throw the domain exception so the service can map this to a
      // 409 the dashboard can render with a useful hint.
      throw new UserAlertRoutingRepository.DuplicateRowException(
          "you already have a routing override for that scope and destination");
    }
  }

  @Override
  public boolean delete(long orgId, UUID userId, long id) {
    pinOrgContextForRls();
    return jdbc.update(
            "DELETE FROM user_alert_routing_overrides WHERE org_id = ? AND user_id = ? AND id = ?",
            orgId,
            userId,
            id)
        > 0;
  }

  private void pinOrgContextForRls() {
    long orgId = OrgContext.requireCurrent();
    jdbc.queryForObject(
        "SELECT set_config('arguslog.org_id', ?, true)", String.class, String.valueOf(orgId));
  }

  private UserAlertRoutingOverride mapRow(ResultSet rs, int rowNum) throws SQLException {
    // ResultSet.wasNull() reports on the immediately-preceding get; read project_id and check
    // null state *before* touching any other column, otherwise the flag refers to that other read.
    long projectId = rs.getLong("project_id");
    Long projectIdOrNull = rs.wasNull() ? null : projectId;
    return new UserAlertRoutingOverride(
        rs.getLong("id"),
        rs.getLong("org_id"),
        (UUID) rs.getObject("user_id"),
        projectIdOrNull,
        rs.getLong("destination_id"),
        Mode.fromString(rs.getString("mode")),
        rs.getTimestamp("created_at").toInstant());
  }
}

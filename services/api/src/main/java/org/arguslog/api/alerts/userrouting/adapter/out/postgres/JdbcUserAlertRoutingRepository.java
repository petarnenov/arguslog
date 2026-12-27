package org.arguslog.api.alerts.userrouting.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.ConnectionCallback;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.alerts.userrouting.application.port.UserAlertRoutingRepository;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;
import org.arguslog.api.security.application.port.CurrentOrganization;

@Singleton
public class JdbcUserAlertRoutingRepository implements UserAlertRoutingRepository {

  private static final String UNIQUE_VIOLATION = "23505";
  private static final String SELECT_COLS =
      "id, org_id, user_id, project_id, destination_id, mode, created_at";

  private final JdbcOperations jdbc;
  private final CurrentOrganization organization;

  public JdbcUserAlertRoutingRepository(JdbcOperations jdbc, CurrentOrganization organization) {
    this.jdbc = jdbc;
    this.organization = organization;
  }

  @Override
  @Transactional(readOnly = true)
  public List<UserAlertRoutingOverride> listForUser(long orgId, UUID userId) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "SELECT "
                      + SELECT_COLS
                      + " FROM user_alert_routing_overrides"
                      + " WHERE org_id = ? AND user_id = ?"
                      + " ORDER BY created_at DESC, id DESC")) {
            ps.setLong(1, orgId);
            ps.setObject(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
              List<UserAlertRoutingOverride> overrides = new ArrayList<>();
              while (rs.next()) {
                overrides.add(mapRow(rs));
              }
              return overrides;
            }
          }
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<UserAlertRoutingOverride> find(long orgId, UUID userId, long id) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "SELECT "
                      + SELECT_COLS
                      + " FROM user_alert_routing_overrides"
                      + " WHERE org_id = ? AND user_id = ? AND id = ?")) {
            ps.setLong(1, orgId);
            ps.setObject(2, userId);
            ps.setLong(3, id);
            return first(ps);
          }
        });
  }

  @Override
  @Transactional
  public UserAlertRoutingOverride upsert(
      long orgId, UUID userId, Long projectId, long destinationId, Mode mode) {
    // UNIQUE (org_id, user_id, project_id, destination_id) is NULLS NOT DISTINCT so the conflict
    // target works for both project-scoped and org-wide rows. A re-upsert refreshes the mode and
    // keeps created_at, so the row does not move in the newest-first list.
    return pinned(
            connection -> {
              try (PreparedStatement ps =
                  connection.prepareStatement(
                      "INSERT INTO user_alert_routing_overrides"
                          + " (org_id, user_id, project_id, destination_id, mode)"
                          + " VALUES (?, ?, ?, ?, ?)"
                          + " ON CONFLICT (org_id, user_id, project_id, destination_id) DO UPDATE"
                          + "    SET mode = EXCLUDED.mode"
                          + " RETURNING "
                          + SELECT_COLS)) {
                ps.setLong(1, orgId);
                ps.setObject(2, userId);
                setNullableLong(ps, 3, projectId);
                ps.setLong(4, destinationId);
                ps.setString(5, mode.dbValue());
                return first(ps);
              }
            })
        .orElseThrow(() -> new IllegalStateException("UPSERT returned no row"));
  }

  @Override
  @Transactional
  public Optional<UserAlertRoutingOverride> update(
      long orgId, UUID userId, long id, Long projectId, long destinationId, Mode mode) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "UPDATE user_alert_routing_overrides"
                      + "    SET project_id = ?, destination_id = ?, mode = ?"
                      + "  WHERE org_id = ? AND user_id = ? AND id = ?"
                      + " RETURNING "
                      + SELECT_COLS)) {
            setNullableLong(ps, 1, projectId);
            ps.setLong(2, destinationId);
            ps.setString(3, mode.dbValue());
            ps.setLong(4, orgId);
            ps.setObject(5, userId);
            ps.setLong(6, id);
            return first(ps);
          } catch (SQLException e) {
            if (!UNIQUE_VIOLATION.equals(e.getSQLState())) {
              throw e;
            }
            // Another row of this user already has the same (project, destination) tuple.
            throw new DuplicateRowException(
                "you already have a routing override for that scope and destination");
          }
        });
  }

  @Override
  @Transactional
  public boolean delete(long orgId, UUID userId, long id) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "DELETE FROM user_alert_routing_overrides"
                      + " WHERE org_id = ? AND user_id = ? AND id = ?")) {
            ps.setLong(1, orgId);
            ps.setObject(2, userId);
            ps.setLong(3, id);
            return ps.executeUpdate() > 0;
          }
        });
  }

  private static void setNullableLong(PreparedStatement ps, int index, Long value)
      throws SQLException {
    if (value == null) {
      ps.setNull(index, Types.BIGINT);
    } else {
      ps.setLong(index, value);
    }
  }

  private static Optional<UserAlertRoutingOverride> first(PreparedStatement query)
      throws SQLException {
    try (ResultSet rs = query.executeQuery()) {
      return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
    }
  }

  /** Runs the work on the transaction's connection with the organization set for RLS. */
  private <R> R pinned(ConnectionCallback<R> work) {
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          return work.call(connection);
        });
  }

  private void pinOrganization(Connection connection) throws SQLException {
    try (PreparedStatement pin =
        connection.prepareStatement("SELECT set_config('arguslog.org_id', ?, true)")) {
      pin.setString(1, String.valueOf(organization.require()));
      pin.execute();
    }
  }

  private static UserAlertRoutingOverride mapRow(ResultSet rs) throws SQLException {
    // wasNull() reports on the immediately preceding get, so check it before reading anything else.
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

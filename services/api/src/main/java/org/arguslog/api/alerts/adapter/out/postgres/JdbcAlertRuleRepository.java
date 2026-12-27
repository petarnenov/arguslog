package org.arguslog.api.alerts.adapter.out.postgres;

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
import org.arguslog.api.alerts.application.port.AlertRuleRepository;
import org.arguslog.api.alerts.application.port.AlertRuleWriteRepository;
import org.arguslog.api.alerts.domain.AlertRule;
import org.arguslog.api.security.application.port.CurrentOrganization;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Singleton
public class JdbcAlertRuleRepository implements AlertRuleRepository, AlertRuleWriteRepository {

  private final JdbcOperations jdbc;
  private final ObjectMapper json;
  private final CurrentOrganization organization;

  public JdbcAlertRuleRepository(
      JdbcOperations jdbc, ObjectMapper json, CurrentOrganization organization) {
    this.jdbc = jdbc;
    this.json = json;
    this.organization = organization;
  }

  @Override
  @Transactional
  public AlertRule create(
      long projectId,
      String name,
      JsonNode conditions,
      JsonNode actions,
      int throttleSeconds,
      boolean enabled) {
    return pinned(
            connection -> {
              try (PreparedStatement ps =
                  connection.prepareStatement(
                      """
                      INSERT INTO alert_rules
                             (project_id, name, conditions, actions, throttle_seconds, enabled)
                           VALUES (?, ?, ?::jsonb, ?::jsonb, ?, ?)
                        RETURNING id, project_id, name, conditions::text, actions::text,
                                  throttle_seconds, enabled, created_at
                      """)) {
                ps.setLong(1, projectId);
                ps.setString(2, name);
                ps.setObject(3, serialize(conditions), Types.OTHER);
                ps.setObject(4, serialize(actions), Types.OTHER);
                ps.setInt(5, throttleSeconds);
                ps.setBoolean(6, enabled);
                return first(ps);
              }
            })
        .orElseThrow(() -> new IllegalStateException("alert rule INSERT returned no row"));
  }

  @Override
  @Transactional(readOnly = true)
  public List<AlertRule> listForProject(long projectId) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  """
                  SELECT id, project_id, name, conditions::text, actions::text,
                         throttle_seconds, enabled, created_at
                    FROM alert_rules
                   WHERE project_id = ?
                   ORDER BY created_at DESC, id DESC
                  """)) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
              List<AlertRule> rules = new ArrayList<>();
              while (rs.next()) {
                rules.add(mapRow(rs));
              }
              return rules;
            }
          }
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<AlertRule> find(long projectId, long id) {
    return pinned(connection -> select(connection, projectId, id));
  }

  @Override
  @Transactional
  public Optional<AlertRule> update(
      long projectId,
      long id,
      String name,
      JsonNode conditions,
      JsonNode actions,
      int throttleSeconds,
      boolean enabled) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  """
                  UPDATE alert_rules
                     SET name = ?, conditions = ?::jsonb, actions = ?::jsonb,
                         throttle_seconds = ?, enabled = ?
                   WHERE project_id = ? AND id = ?
                  """)) {
            ps.setString(1, name);
            ps.setString(2, serialize(conditions));
            ps.setString(3, serialize(actions));
            ps.setInt(4, throttleSeconds);
            ps.setBoolean(5, enabled);
            ps.setLong(6, projectId);
            ps.setLong(7, id);
            return ps.executeUpdate() == 0 ? Optional.empty() : select(connection, projectId, id);
          }
        });
  }

  @Override
  @Transactional
  public boolean delete(long projectId, long id) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "DELETE FROM alert_rules WHERE project_id = ? AND id = ?")) {
            ps.setLong(1, projectId);
            ps.setLong(2, id);
            return ps.executeUpdate() > 0;
          }
        });
  }

  private Optional<AlertRule> select(Connection connection, long projectId, long id)
      throws SQLException {
    try (PreparedStatement ps =
        connection.prepareStatement(
            """
            SELECT id, project_id, name, conditions::text, actions::text,
                   throttle_seconds, enabled, created_at
              FROM alert_rules
             WHERE project_id = ? AND id = ?
            """)) {
      ps.setLong(1, projectId);
      ps.setLong(2, id);
      return first(ps);
    }
  }

  private Optional<AlertRule> first(PreparedStatement query) throws SQLException {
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

  private AlertRule mapRow(ResultSet rs) throws SQLException {
    return new AlertRule(
        rs.getLong("id"),
        rs.getLong("project_id"),
        rs.getString("name"),
        parse(rs.getString("conditions")),
        parse(rs.getString("actions")),
        rs.getInt("throttle_seconds"),
        rs.getBoolean("enabled"),
        rs.getTimestamp("created_at").toInstant());
  }

  private String serialize(JsonNode node) {
    try {
      return json.writeValueAsString(node);
    } catch (JacksonException e) {
      throw new IllegalStateException("alert rule JSON serialize failed", e);
    }
  }

  private JsonNode parse(String raw) {
    try {
      return json.readTree(raw);
    } catch (JacksonException e) {
      throw new IllegalStateException("alert_rules row had invalid JSON: " + raw, e);
    }
  }
}

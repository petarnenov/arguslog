package org.arguslog.worker.alert.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.arguslog.worker.alert.application.port.AlertRuleRepository;
import org.arguslog.worker.alert.domain.AlertRule;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Singleton
public class JdbcAlertRuleRepository implements AlertRuleRepository {

  // Filtered to enabled rows so a quiescent rule doesn't pay the JSON parse cost on every event.
  // The partial index `idx_alert_rules_project ... WHERE enabled` from V1 covers the lookup.
  private static final String SELECT_ENABLED_FOR_PROJECT_SQL =
      """
      SELECT id, project_id, name, conditions::text AS conditions_json,
             actions::text AS actions_json, throttle_seconds
        FROM alert_rules
       WHERE project_id = ? AND enabled = TRUE
      """;

  private final JdbcOperations jdbc;
  private final ObjectMapper mapper;

  public JdbcAlertRuleRepository(JdbcOperations jdbc, ObjectMapper mapper) {
    this.jdbc = jdbc;
    this.mapper = mapper;
  }

  @Override
  public List<AlertRule> enabledForProject(long projectId) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(SELECT_ENABLED_FOR_PROJECT_SQL)) {
            statement.setLong(1, projectId);
            try (ResultSet rows = statement.executeQuery()) {
              List<AlertRule> rules = new ArrayList<>();
              while (rows.next()) {
                rules.add(map(rows));
              }
              return rules;
            }
          }
        });
  }

  private AlertRule map(ResultSet rows) throws SQLException {
    return new AlertRule(
        rows.getLong("id"),
        rows.getLong("project_id"),
        rows.getString("name"),
        parse(rows.getString("conditions_json")),
        parse(rows.getString("actions_json")),
        rows.getInt("throttle_seconds"));
  }

  private JsonNode parse(String raw) {
    try {
      return mapper.readTree(raw);
    } catch (JacksonException e) {
      throw new IllegalStateException("alert_rules row had invalid JSON: " + raw, e);
    }
  }
}

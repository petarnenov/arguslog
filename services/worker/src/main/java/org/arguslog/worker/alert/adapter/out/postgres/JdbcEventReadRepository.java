package org.arguslog.worker.alert.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Optional;
import org.arguslog.worker.alert.application.port.EventReadRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Single-method read port over the {@code events} table. The events table is a Timescale hypertable
 * partitioned on {@code received_at}; the (issue_id, received_at DESC) lookup hits the default
 * chunk index. We don't paginate — the only consumer (GithubIssueAlertDispatcher) wants just the
 * most recent event for an issue, full stop.
 */
@Singleton
public class JdbcEventReadRepository implements EventReadRepository {

  private static final Logger log = LoggerFactory.getLogger(JdbcEventReadRepository.class);

  private static final String LATEST_PAYLOAD_SQL =
      """
      SELECT payload
        FROM events
       WHERE project_id = ?
         AND issue_id   = ?
       ORDER BY received_at DESC
       LIMIT 1
      """;

  private final JdbcOperations jdbc;
  private final ObjectMapper json;

  public JdbcEventReadRepository(JdbcOperations jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  public Optional<JsonNode> findLatestPayloadForIssue(long projectId, long issueId) {
    return latestPayload(projectId, issueId).flatMap(raw -> parse(raw, projectId, issueId));
  }

  private Optional<String> latestPayload(long projectId, long issueId) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(LATEST_PAYLOAD_SQL)) {
            statement.setLong(1, projectId);
            statement.setLong(2, issueId);
            try (ResultSet rows = statement.executeQuery()) {
              return rows.next() ? Optional.ofNullable(rows.getString(1)) : Optional.empty();
            }
          }
        });
  }

  private Optional<JsonNode> parse(String raw, long projectId, long issueId) {
    try {
      return Optional.of(json.readTree(raw));
    } catch (JacksonException e) {
      // Hit if a row got persisted with malformed JSON (shouldn't happen — write path goes
      // through Jackson too). Treat as "no payload" rather than failing the entire dispatch.
      log.warn(
          "events.payload for issue {} (project {}) is not valid JSON: {}",
          issueId,
          projectId,
          e.getMessage());
      return Optional.empty();
    }
  }
}

package org.arguslog.api.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.application.CursorCodec;
import org.arguslog.api.application.port.EventRepository;
import org.arguslog.api.domain.Event;
import org.arguslog.api.security.application.port.CurrentOrganization;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Singleton
public class JdbcEventRepository implements EventRepository {

  // (received_at, id) tuple comparison handles UUID id ordering correctly in PG.
  // Tightly
  // bounded to issue_id so the chunk planner stays selective on Timescale.
  private static final String PAGE_SQL =
      """
      SELECT id, issue_id, project_id, received_at, payload::text AS payload_json
        FROM events
       WHERE issue_id = ?
         AND (? IS NULL OR (received_at, id) < (?::timestamptz, ?::uuid))
       ORDER BY received_at DESC, id DESC
       LIMIT ?
      """;

  private final JdbcOperations jdbc;
  private final CurrentOrganization organization;
  private final ObjectMapper mapper;

  public JdbcEventRepository(
      JdbcOperations jdbc, CurrentOrganization organization, ObjectMapper mapper) {
    this.jdbc = jdbc;
    this.organization = organization;
    this.mapper = mapper;
  }

  @Override
  @Transactional(readOnly = true)
  public List<Event> page(long issueId, Optional<CursorCodec.UuidCursor> cursor, int limit) {
    Timestamp cursorTs = cursor.map(c -> Timestamp.from(c.instant())).orElse(null);
    String cursorId = cursor.map(c -> c.id().toString()).orElse(null);
    Boolean cursorPresence = cursor.isPresent() ? Boolean.TRUE : null;

    return jdbc.execute(
        connection -> {
          Sql.pinOrganization(connection, organization.require());
          return Sql.list(
              connection,
              PAGE_SQL,
              this::mapRow,
              issueId,
              new Sql.Typed(cursorPresence, Types.BOOLEAN),
              new Sql.Typed(cursorTs, Types.TIMESTAMP),
              new Sql.Typed(cursorId, Types.OTHER),
              limit);
        });
  }

  private Event mapRow(ResultSet row) throws SQLException {
    JsonNode payload;
    try {
      payload = mapper.readTree(row.getString("payload_json"));
    } catch (JacksonException e) {
      throw new IllegalStateException(
          "events.payload was not valid JSON for event " + row.getString("id"), e);
    }
    return new Event(
        UUID.fromString(row.getString("id")),
        row.getLong("issue_id"),
        row.getLong("project_id"),
        row.getTimestamp("received_at").toInstant(),
        payload);
  }
}

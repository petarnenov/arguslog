package org.arguslog.worker.event.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.TransactionOperations;
import io.micronaut.transaction.TransactionStatus;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Optional;
import org.arguslog.worker.event.application.port.EventRejectedException;
import org.arguslog.worker.event.application.port.EventStore;
import org.arguslog.worker.event.application.port.RetryableStorageException;
import org.arguslog.worker.event.domain.Fingerprint;
import org.arguslog.worker.event.domain.IncomingEvent;

@Singleton
public class JdbcEventStore implements EventStore {

  /**
   * Atomically upserts the issue row keyed by (project_id, fingerprint) and bumps stats. Uses ON
   * CONFLICT DO UPDATE so concurrent worker replicas can't race; the xmax trick reports whether a
   * row was actually inserted (vs. updated).
   *
   * <p>Auto-regression: when an event arrives on an issue that was previously {@code resolved}, we
   * flip status back to {@code unresolved}. This is the "the bug came back" signal — the triage UI
   * sorts/filters on status, so the issue reappears in the unresolved queue without losing its
   * history. {@code ignored} is intentionally NOT flipped — ignoring is "I never want to hear about
   * this again", whereas resolved is "I fixed it and want to know if it returns".
   */
  // first_seen_release_id is resolved by an in-SQL sub-select against `releases` so we don't
  // need a parallel repository port. The sub-select returns NULL when (project_id, version)
  // doesn't match — desired behaviour (event tagged with an unknown release leaves the column
  // NULL rather than failing the insert). On UPDATE, the column is intentionally NOT touched:
  // "first seen" is immutable.
  private static final String UPSERT_ISSUE_SQL =
      """
      INSERT INTO issues (project_id, environment_id, fingerprint, status, level, title, culprit,
                          first_seen_at, last_seen_at, occurrence_count, first_seen_release_id)
           VALUES (?, NULL, ?, 'unresolved', ?::event_level, ?, ?, ?, ?, 1,
                   (SELECT id FROM releases
                     WHERE project_id = ? AND version = ?
                     LIMIT 1))
      ON CONFLICT (project_id, environment_id, fingerprint)
        DO UPDATE SET last_seen_at     = GREATEST(issues.last_seen_at, EXCLUDED.last_seen_at),
                      occurrence_count = issues.occurrence_count + 1,
                      status           = CASE
                                           WHEN issues.status = 'resolved' THEN 'unresolved'::issue_status
                                           ELSE issues.status
                                         END
        RETURNING id, (xmax = 0) AS is_insert,
                  level::text AS level_text, first_seen_at, last_seen_at, occurrence_count
      """;

  private static final String INSERT_EVENT_SQL =
      """
      INSERT INTO events (id, issue_id, project_id, environment_id, received_at, payload)
           VALUES (?, ?, ?, NULL, ?, ?::jsonb)
      ON CONFLICT (id, received_at) DO NOTHING
      """;

  private static final String SELECT_STORED_SQL =
      """
      SELECT i.id, (i.first_seen_at = e.received_at) AS is_insert, i.level::text AS level_text,
             i.first_seen_at, i.last_seen_at, i.occurrence_count
        FROM events e
        JOIN issues i ON i.id = e.issue_id
       WHERE e.id = ? AND e.received_at = ? AND e.project_id = ?
      """;

  // Postgres can't have ON CONFLICT (project_id, environment_id, fingerprint) when environment_id
  // is NULL — the unique index treats NULL as distinct. We work around by enforcing uniqueness in
  // a partial index that treats NULL as a fixed sentinel. See V2 migration.
  private final JdbcOperations jdbc;
  private final TransactionOperations<Connection> transactions;

  public JdbcEventStore(JdbcOperations jdbc, TransactionOperations<Connection> transactions) {
    this.jdbc = jdbc;
    this.transactions = transactions;
  }

  @Override
  public PersistResult persist(
      IncomingEvent event, Fingerprint fingerprint, String releaseVersion) {
    try {
      return transactions
          .executeWrite(status -> storeOnce(status, event, fingerprint, releaseVersion))
          .orElseGet(() -> readStored(event));
    } catch (RuntimeException e) {
      throw translate(e);
    }
  }

  /**
   * Empty when the event is already stored. The issue update is then rolled back, so a redelivery
   * does not count the event again.
   */
  private Optional<PersistResult> storeOnce(
      TransactionStatus<Connection> status,
      IncomingEvent event,
      Fingerprint fingerprint,
      String releaseVersion) {
    PersistResult row = upsertIssue(event, fingerprint, releaseVersion);
    if (!insertEvent(event, row.issueId())) {
      status.setRollbackOnly();
      return Optional.empty();
    }
    return Optional.of(row);
  }

  private PersistResult upsertIssue(
      IncomingEvent event, Fingerprint fingerprint, String releaseVersion) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(UPSERT_ISSUE_SQL)) {
            statement.setLong(1, event.projectId());
            statement.setString(2, fingerprint.hash());
            statement.setString(3, fingerprint.level().dbValue());
            statement.setString(4, fingerprint.title());
            statement.setString(5, fingerprint.culprit());
            statement.setTimestamp(6, Timestamp.from(event.receivedAt()));
            statement.setTimestamp(7, Timestamp.from(event.receivedAt()));
            // Sub-select args (project_id + version). A null version matches no release, so the
            // column lands NULL — same result as no match.
            statement.setLong(8, event.projectId());
            statement.setString(9, releaseVersion);
            return singleRow(statement)
                .orElseThrow(
                    () ->
                        new IllegalStateException("Issue upsert returned no row — schema drift?"));
          }
        });
  }

  private boolean insertEvent(IncomingEvent event, long issueId) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(INSERT_EVENT_SQL)) {
            statement.setObject(1, event.eventId(), Types.OTHER);
            statement.setLong(2, issueId);
            statement.setLong(3, event.projectId());
            statement.setTimestamp(4, Timestamp.from(event.receivedAt()));
            statement.setObject(5, event.rawPayload(), Types.OTHER);
            return statement.executeUpdate() > 0;
          }
        });
  }

  /** The stored event names its issue; symbolication may give a redelivery another fingerprint. */
  private PersistResult readStored(IncomingEvent event) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_STORED_SQL)) {
            statement.setObject(1, event.eventId(), Types.OTHER);
            statement.setTimestamp(2, Timestamp.from(event.receivedAt()));
            statement.setLong(3, event.projectId());
            return singleRow(statement)
                .orElseThrow(
                    () ->
                        new EventRejectedException(
                            "the event id is already used by another event", null));
          }
        });
  }

  private static Optional<PersistResult> singleRow(PreparedStatement statement)
      throws SQLException {
    try (ResultSet rows = statement.executeQuery()) {
      if (!rows.next()) {
        return Optional.empty();
      }
      return Optional.of(
          new PersistResult(
              rows.getLong("id"),
              rows.getBoolean("is_insert"),
              rows.getString("level_text"),
              rows.getTimestamp("first_seen_at").toInstant(),
              rows.getTimestamp("last_seen_at").toInstant(),
              rows.getLong("occurrence_count")));
    }
  }

  /**
   * SQLSTATE classes 22 (bad data) and 23 (constraint violation) fail the same way on every
   * attempt. The database message is not repeated, because it can quote the event payload.
   */
  private static RuntimeException translate(RuntimeException failure) {
    if (failure instanceof EventRejectedException) {
      return failure;
    }
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql && isPermanent(sql.getSQLState())) {
        return new EventRejectedException(
            "rejected by the database, SQLSTATE " + sql.getSQLState(), failure);
      }
    }
    return new RetryableStorageException(
        "event storage failed: " + failure.getClass().getSimpleName(), failure);
  }

  private static boolean isPermanent(String sqlState) {
    return sqlState != null && (sqlState.startsWith("22") || sqlState.startsWith("23"));
  }
}

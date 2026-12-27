package org.arguslog.ingest.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import org.arguslog.ingest.application.port.MonthlyQuotaCounter;

/**
 * Atomic UPSERT-with-check. Single round-trip:
 *
 * <ul>
 *   <li>If no row exists for {@code (org_id, period_start)} — INSERT with count=1, treat as allowed
 *       (1 ≤ cap is always true for cap > 0; if cap is 0 the WHERE on the DO UPDATE branch never
 *       fires, but the INSERT does — guard there too).
 *   <li>If a row exists and its count is below cap — increment, return new count.
 *   <li>If a row exists and its count is at-or-above cap — DO UPDATE's WHERE blocks the write,
 *       RETURNING is empty, caller treats as quota exceeded.
 * </ul>
 */
@Singleton
public class JdbcMonthlyQuotaCounter implements MonthlyQuotaCounter {

  private static final String SQL =
      """
      INSERT INTO quotas (org_id, period_start, events_count)
           VALUES (?, ?, 1)
      ON CONFLICT (org_id, period_start) DO UPDATE
           SET events_count = quotas.events_count + 1
         WHERE quotas.events_count < ?
      RETURNING events_count
      """;

  private final JdbcOperations jdbc;

  public JdbcMonthlyQuotaCounter(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean tryConsume(long orgId, LocalDate periodStart, long cap) {
    if (cap <= 0) return false; // FREE-but-disabled or misconfigured tier
    return jdbc.execute(connection -> increment(connection, orgId, periodStart, cap));
  }

  private static boolean increment(
      Connection connection, long orgId, LocalDate periodStart, long cap) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(SQL)) {
      statement.setLong(1, orgId);
      statement.setDate(2, Date.valueOf(periodStart));
      statement.setLong(3, cap);
      try (ResultSet rows = statement.executeQuery()) {
        return rows.next();
      }
    }
  }
}

package org.arguslog.worker.retention.adapter.out.postgres;

import io.micronaut.data.exceptions.DataAccessException;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.arguslog.billing.PlanTier;
import org.arguslog.worker.retention.application.port.OrgRetentionRepository;
import org.arguslog.worker.retention.domain.OrgRetention;

/**
 * Reads each org's owner tier (V30+: {@code users.tier}) + {@code retention_days_override} and
 * computes effective retention in Java. Tier→duration mapping lives in {@link PlanTier} so it stays
 * in one place (the SQL stays free of CASE statements that would drift from the enum).
 *
 * <p>Filtered in-memory rather than in SQL because org counts are small (one row per tenant) and
 * the alternative would duplicate the tier defaults across SQL + Java.
 */
@Singleton
public class JdbcOrgRetentionRepository implements OrgRetentionRepository {

  // Resolve each org's effective tier by JOIN-ing through its primary owner (highest-tier +
  // earliest-membership tiebreak, same picker the rest of the codebase uses). Ownerless orgs
  // (rare orphans) default to REGULAR via the COALESCE.
  private static final String SELECT_ALL =
      """
      SELECT o.id,
             COALESCE(ou.tier::text, 'regular') AS tier,
             o.retention_days_override
        FROM organizations o
        LEFT JOIN LATERAL (
          SELECT m.user_id
            FROM org_members m
            JOIN users u ON u.id = m.user_id
           WHERE m.org_id = o.id AND m.role = 'owner'::org_role
           ORDER BY CASE u.tier
                      WHEN 'platinum' THEN 4
                      WHEN 'gold'     THEN 3
                      WHEN 'silver'   THEN 2
                      WHEN 'regular'  THEN 1
                      ELSE 0
                    END DESC,
                    m.added_at ASC
           LIMIT 1
        ) AS owner ON TRUE
        LEFT JOIN users ou ON ou.id = owner.user_id
      """;

  private final JdbcOperations jdbc;

  public JdbcOrgRetentionRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<OrgRetention> orgsBelowFloor(Duration floor) {
    try {
      return jdbc.execute(
          connection -> {
            try (PreparedStatement stmt = connection.prepareStatement(SELECT_ALL);
                ResultSet rs = stmt.executeQuery()) {
              return readBelow(rs, floor);
            }
          });
    } catch (DataAccessException e) {
      throw new RuntimeException("Failed to read org retention", e);
    }
  }

  private static List<OrgRetention> readBelow(ResultSet rs, Duration floor) throws SQLException {
    List<OrgRetention> out = new ArrayList<>();
    while (rs.next()) {
      long orgId = rs.getLong(1);
      PlanTier tier = PlanTier.fromDbValue(rs.getString(2));
      int overrideDays = rs.getInt(3);
      boolean hasOverride = !rs.wasNull();
      Duration effective = hasOverride ? Duration.ofDays(overrideDays) : tier.retention();
      if (effective.compareTo(floor) < 0) {
        out.add(new OrgRetention(orgId, effective));
      }
    }
    return out;
  }
}

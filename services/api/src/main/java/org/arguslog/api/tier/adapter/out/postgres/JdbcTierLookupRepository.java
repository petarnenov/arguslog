package org.arguslog.api.tier.adapter.out.postgres;

import io.micronaut.data.connection.annotation.Connectable;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.tier.application.port.TierLookupRepository;
import org.arguslog.billing.PlanTier;

@Singleton
public class JdbcTierLookupRepository implements TierLookupRepository {

  private final JdbcOperations jdbc;

  public JdbcTierLookupRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Connectable
  public Optional<PlanTier> findTier(long orgId) {
    // Multi-owner orgs inherit the most generous owner's tier. Ownerless orgs (rare orphans)
    // return empty so callers fall back to PlanTier.REGULAR explicitly.
    List<String> raws =
        jdbc.execute(
            connection -> {
              try (PreparedStatement statement =
                  connection.prepareStatement(
                      """
                      SELECT u.tier::text AS tier
                        FROM org_members m
                        JOIN users u ON u.id = m.user_id
                       WHERE m.org_id = ? AND m.role = 'owner'::org_role
                      """)) {
                statement.setLong(1, orgId);
                try (ResultSet rs = statement.executeQuery()) {
                  List<String> tiers = new ArrayList<>();
                  while (rs.next()) {
                    tiers.add(rs.getString("tier"));
                  }
                  return tiers;
                }
              }
            });
    if (raws.isEmpty()) return Optional.empty();
    PlanTier best = PlanTier.REGULAR;
    for (String raw : raws) {
      PlanTier t = PlanTier.fromDbValue(raw);
      if (t.ordinal() > best.ordinal()) best = t;
    }
    return Optional.of(best);
  }

  @Override
  @Connectable
  public Optional<PlanTier> findTierForUser(UUID userId) {
    return findForUser(
        "SELECT tier::text FROM users WHERE id = ?",
        userId,
        rs -> PlanTier.fromDbValue(rs.getString(1)));
  }

  @Override
  @Connectable
  public Optional<TierGrantSnapshot> findActiveTierGrant(UUID userId) {
    return findForUser(
        """
        SELECT u.tier_expires_at,
               u.tier_reason,
               gb.email AS granted_by_email
          FROM users u
          LEFT JOIN users gb ON gb.id = u.tier_granted_by
         WHERE u.id = ?
           AND u.tier_expires_at IS NOT NULL
           AND u.tier_expires_at > NOW()
        """,
        userId,
        rs -> {
          Timestamp expiresAt = rs.getTimestamp("tier_expires_at");
          return new TierGrantSnapshot(
              expiresAt == null ? null : expiresAt.toInstant(),
              rs.getString("tier_reason"),
              rs.getString("granted_by_email"));
        });
  }

  private <T> Optional<T> findForUser(String sql, UUID userId, Row<T> row) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, userId);
            try (ResultSet rs = statement.executeQuery()) {
              return rs.next() ? Optional.of(row.map(rs)) : Optional.empty();
            }
          }
        });
  }

  @FunctionalInterface
  private interface Row<T> {
    T map(ResultSet rs) throws SQLException;
  }
}

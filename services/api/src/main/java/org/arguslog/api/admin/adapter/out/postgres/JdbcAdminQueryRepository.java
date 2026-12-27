package org.arguslog.api.admin.adapter.out.postgres;

import io.micronaut.data.connection.annotation.Connectable;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.admin.application.port.AdminQueryPort;
import org.arguslog.api.admin.domain.AdminAuditEntry;
import org.arguslog.api.admin.domain.AdminOrgRow;
import org.arguslog.api.admin.domain.AdminStats;
import org.arguslog.api.admin.domain.AdminUserRow;
import org.arguslog.api.admin.domain.BonusGrant;

// Admin reads are deliberately not transactional: stats() answers zero for a count that fails, and
// a
// shared transaction would fail every count after the first failed one.
@Singleton
public class JdbcAdminQueryRepository implements AdminQueryPort {

  private final JdbcOperations jdbc;

  public JdbcAdminQueryRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Connectable
  public AdminStats stats() {
    long users = countOrZero("SELECT COUNT(*) FROM users");
    long orgs = countOrZero("SELECT COUNT(*) FROM organizations");
    long projects = countOrZero("SELECT COUNT(*) FROM projects WHERE archived_at IS NULL");
    long issues = countOrZero("SELECT COUNT(*) FROM issues");
    long grants =
        countOrZero(
            "SELECT COUNT(*) FROM users WHERE tier_expires_at IS NOT NULL AND tier_expires_at > NOW()");

    Map<String, Long> byTier = new HashMap<>();
    query(
        """
        SELECT effective_tier AS tier, COUNT(*) AS n
          FROM (
            SELECT DISTINCT ON (o.id)
                   o.id,
                   COALESCE(u.tier::text, 'regular') AS effective_tier
              FROM organizations o
              LEFT JOIN org_members m ON m.org_id = o.id AND m.role = 'owner'::org_role
              LEFT JOIN users u ON u.id = m.user_id
             ORDER BY o.id,
                      CASE u.tier
                        WHEN 'platinum' THEN 4
                        WHEN 'gold'     THEN 3
                        WHEN 'silver'   THEN 2
                        WHEN 'regular'  THEN 1
                        ELSE 0
                      END DESC NULLS LAST,
                      m.added_at ASC NULLS LAST
          ) AS effective
         GROUP BY effective_tier
        """,
        statement -> {},
        rs -> byTier.put(rs.getString("tier"), rs.getLong("n")));

    long e7 = sumEvents(7);
    long e30 = sumEvents(30);
    return new AdminStats(users, orgs, projects, issues, byTier, grants, e7, e30);
  }

  private long sumEvents(int days) {
    try {
      return queryCount(
          "SELECT COUNT(*) FROM events WHERE received_at > NOW() - (? || ' days')::interval",
          statement -> statement.setString(1, String.valueOf(days)));
    } catch (Exception e) {
      return 0L;
    }
  }

  private long countOrZero(String sql) {
    try {
      return queryCount(sql, statement -> {});
    } catch (Exception e) {
      return 0L;
    }
  }

  @Override
  @Connectable
  public List<AdminUserRow> listUsers(String search, int offset, int limit) {
    String like = toLikeOrNull(search);
    return query(
        """
        SELECT
          u.id              AS user_id,
          u.email           AS email,
          u.display_name    AS display_name,
          u.created_at      AS created_at,
          (SELECT COUNT(*) FROM org_members m WHERE m.user_id = u.id AND m.role = 'owner') AS owned,
          (SELECT COUNT(*) FROM org_members m WHERE m.user_id = u.id AND m.role <> 'owner') AS membered,
          u.tier::text AS tier
        FROM users u
        WHERE (?::text IS NULL
               OR LOWER(u.email) LIKE ?
               OR LOWER(COALESCE(u.display_name, '')) LIKE ?)
        ORDER BY u.created_at DESC
        LIMIT ? OFFSET ?
        """,
        statement -> {
          bindSearch(statement, like);
          statement.setInt(4, limit);
          statement.setInt(5, offset);
        },
        rs ->
            new AdminUserRow(
                (UUID) rs.getObject("user_id"),
                rs.getString("email"),
                rs.getString("display_name"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getInt("owned"),
                rs.getInt("membered"),
                rs.getString("tier")));
  }

  @Override
  @Connectable
  public long countUsers(String search) {
    String like = toLikeOrNull(search);
    return queryCount(
        """
        SELECT COUNT(*)
          FROM users u
         WHERE (?::text IS NULL
                OR LOWER(u.email) LIKE ?
                OR LOWER(COALESCE(u.display_name, '')) LIKE ?)
        """,
        statement -> bindSearch(statement, like));
  }

  @Override
  @Connectable
  public List<AdminOrgRow> listOrgs(String search, int offset, int limit) {
    String like = toLikeOrNull(search);
    return query(
        orgQuery(true, true),
        statement -> {
          bindSearch(statement, like);
          statement.setInt(4, limit);
          statement.setInt(5, offset);
        },
        this::mapOrgRow);
  }

  @Override
  @Connectable
  public long countOrgs(String search) {
    String like = toLikeOrNull(search);
    return queryCount(
        """
        SELECT COUNT(*)
          FROM organizations o
         WHERE (?::text IS NULL
                OR LOWER(o.slug) LIKE ?
                OR LOWER(o.name) LIKE ?)
        """,
        statement -> bindSearch(statement, like));
  }

  @Override
  @Connectable
  public Optional<AdminOrgRow> getOrg(long orgId) {
    return query(orgQuery(false, false), statement -> statement.setLong(1, orgId), this::mapOrgRow)
        .stream()
        .findFirst();
  }

  private String orgQuery(boolean withSearch, boolean withPaging) {
    StringBuilder sb = new StringBuilder();
    sb.append(
        """
        SELECT
          o.id                       AS org_id,
          o.slug                     AS slug,
          o.name                     AS name,
          ou.tier::text              AS tier,
          o.created_at               AS created_at,
          owner.user_id              AS owner_id,
          ou.email                   AS owner_email,
          (SELECT COUNT(*) FROM projects p WHERE p.org_id = o.id AND p.archived_at IS NULL) AS projects,
          (SELECT COUNT(*) FROM org_members m WHERE m.org_id = o.id) AS members,
          COALESCE((
            SELECT COUNT(*)::bigint
              FROM events e
              JOIN projects p ON p.id = e.project_id
             WHERE p.org_id = o.id
               AND e.received_at > NOW() - INTERVAL '30 days'
          ), 0) AS events30d,
          ou.tier_expires_at         AS tier_expires_at,
          ou.tier_reason             AS tier_reason,
          (SELECT bu.email FROM users bu WHERE bu.id = ou.tier_granted_by) AS tier_granted_by_email
        FROM organizations o
        LEFT JOIN LATERAL (
          SELECT m.user_id
            FROM org_members m
            JOIN users u ON u.id = m.user_id
           WHERE m.org_id = o.id AND m.role = 'owner'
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
        """);
    if (withSearch) {
      sb.append(" WHERE (?::text IS NULL OR LOWER(o.slug) LIKE ? OR LOWER(o.name) LIKE ?)\n");
      sb.append(" ORDER BY o.created_at DESC\n");
    } else {
      sb.append(" WHERE o.id = ?\n");
    }
    if (withPaging) {
      sb.append(" LIMIT ? OFFSET ?\n");
    }
    return sb.toString();
  }

  private AdminOrgRow mapOrgRow(ResultSet rs) throws SQLException {
    return new AdminOrgRow(
        rs.getLong("org_id"),
        rs.getString("slug"),
        rs.getString("name"),
        rs.getString("tier"),
        rs.getTimestamp("created_at").toInstant(),
        (UUID) rs.getObject("owner_id"),
        rs.getString("owner_email"),
        rs.getInt("projects"),
        rs.getInt("members"),
        rs.getLong("events30d"),
        toInstant(rs, "tier_expires_at"),
        rs.getString("tier_reason"),
        rs.getString("tier_granted_by_email"));
  }

  private static Instant toInstant(ResultSet rs, String column) throws SQLException {
    Timestamp ts = rs.getTimestamp(column);
    return ts == null ? null : ts.toInstant();
  }

  @Override
  @Transactional
  public void recordUserGrant(
      UUID userId, String tier, Instant until, UUID grantedBy, String reason) {
    update(
        """
        UPDATE users
           SET tier             = ?::org_tier,
               tier_expires_at  = ?,
               tier_granted_by  = ?,
               tier_granted_at  = NOW(),
               tier_reason      = ?
         WHERE id = ?
        """,
        statement -> {
          statement.setString(1, tier.toLowerCase(Locale.ROOT));
          if (until == null) {
            statement.setNull(2, Types.TIMESTAMP);
          } else {
            statement.setTimestamp(2, Timestamp.from(until));
          }
          statement.setObject(3, grantedBy);
          statement.setString(4, reason);
          statement.setObject(5, userId);
        });
  }

  @Override
  @Transactional
  public void revokeUserGrant(UUID userId) {
    update(
        """
        UPDATE users
           SET tier             = 'regular'::org_tier,
               tier_expires_at  = NULL,
               tier_granted_by  = NULL,
               tier_granted_at  = NULL,
               tier_reason      = NULL
         WHERE id = ?
        """,
        statement -> statement.setObject(1, userId));
  }

  @Override
  @Connectable
  public Optional<BonusGrant> findActiveUserBonus(UUID userId) {
    return query(
            """
            SELECT u.tier_expires_at,
                   u.tier_granted_at,
                   u.tier_granted_by,
                   gb.email AS granted_by_email,
                   u.tier_reason
              FROM users u
              LEFT JOIN users gb ON gb.id = u.tier_granted_by
             WHERE u.id = ?
               AND u.tier_expires_at IS NOT NULL
               AND u.tier_expires_at > NOW()
            """,
            statement -> statement.setObject(1, userId),
            rs ->
                new BonusGrant(
                    toInstant(rs, "tier_expires_at"),
                    toInstant(rs, "tier_granted_at"),
                    (UUID) rs.getObject("tier_granted_by"),
                    rs.getString("granted_by_email"),
                    rs.getString("tier_reason")))
        .stream()
        .findFirst();
  }

  @Override
  @Connectable
  public List<AdminAuditEntry> listAudit(int offset, int limit) {
    return query(
        """
        SELECT id, ts, admin_user, admin_email, action, target_type, target_id, payload::text AS payload
          FROM admin_audit_log
         ORDER BY ts DESC
         LIMIT ? OFFSET ?
        """,
        statement -> {
          statement.setInt(1, limit);
          statement.setInt(2, offset);
        },
        rs ->
            new AdminAuditEntry(
                rs.getLong("id"),
                rs.getObject("ts", OffsetDateTime.class).toInstant(),
                (UUID) rs.getObject("admin_user"),
                rs.getString("admin_email"),
                rs.getString("action"),
                rs.getString("target_type"),
                rs.getString("target_id"),
                rs.getString("payload")));
  }

  @Override
  @Connectable
  public long countAudit() {
    return queryCount("SELECT COUNT(*) FROM admin_audit_log", statement -> {});
  }

  @Override
  @Transactional
  public void writeAudit(
      UUID adminUser,
      String adminEmail,
      String action,
      String targetType,
      String targetId,
      String payloadJson) {
    update(
        """
        INSERT INTO admin_audit_log (admin_user, admin_email, action, target_type, target_id, payload)
        VALUES (?, ?, ?, ?, ?, ?::jsonb)
        """,
        statement -> {
          statement.setObject(1, adminUser);
          statement.setString(2, adminEmail);
          statement.setString(3, action);
          statement.setString(4, targetType);
          statement.setString(5, targetId);
          statement.setString(6, payloadJson == null ? "{}" : payloadJson);
        });
  }

  private long queryCount(String sql, Binder binder) {
    return query(sql, binder, rs -> rs.getLong(1)).getFirst();
  }

  private <T> List<T> query(String sql, Binder binder, Row<T> row) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            try (ResultSet rs = statement.executeQuery()) {
              List<T> rows = new ArrayList<>();
              while (rs.next()) {
                rows.add(row.map(rs));
              }
              return rows;
            }
          }
        });
  }

  private void update(String sql, Binder binder) {
    jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            return statement.executeUpdate();
          }
        });
  }

  private static void bindSearch(PreparedStatement statement, String like) throws SQLException {
    for (int position = 1; position <= 3; position++) {
      statement.setString(position, like);
    }
  }

  private static String toLikeOrNull(String search) {
    if (search == null) return null;
    String trimmed = search.trim().toLowerCase(Locale.ROOT);
    if (trimmed.isEmpty()) return null;
    return "%" + trimmed.replace("%", "\\%").replace("_", "\\_") + "%";
  }

  @FunctionalInterface
  private interface Binder {
    void bind(PreparedStatement statement) throws SQLException;
  }

  @FunctionalInterface
  private interface Row<T> {
    T map(ResultSet rs) throws SQLException;
  }
}

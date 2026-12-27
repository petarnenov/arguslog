package org.arguslog.api.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.application.port.MembershipRepository;
import org.arguslog.api.application.port.MembershipWriteRepository;
import org.arguslog.api.domain.Member;

@Singleton
public class JdbcMembershipRepository implements MembershipRepository, MembershipWriteRepository {

  private static final String LIST_MEMBERS =
      """
      SELECT u.id AS user_id,
             u.email,
             u.display_name,
             m.role::text AS role,
             m.added_at,
             (u.last_seen_at IS NULL) AS pending
        FROM org_members m
        JOIN users u ON u.id = m.user_id
       WHERE m.org_id = ?
       ORDER BY m.added_at ASC
      """;

  private static final String PRIMARY_OWNER =
      """
      SELECT m.user_id
        FROM org_members m
        JOIN users u ON u.id = m.user_id
       WHERE m.org_id = ? AND m.role = 'owner'::org_role
       ORDER BY CASE u.tier
                  WHEN 'platinum' THEN 4
                  WHEN 'gold'     THEN 3
                  WHEN 'silver'   THEN 2
                  WHEN 'regular'  THEN 1
                  ELSE 0
                END DESC,
                m.added_at ASC
       LIMIT 1
      """;

  private static final String PRIMARY_OWNED_ORG =
      """
      SELECT m.org_id
        FROM org_members m
       WHERE m.user_id = ? AND m.role = 'owner'::org_role
       ORDER BY m.added_at ASC
       LIMIT 1
      """;

  private static final String ADD_MEMBER =
      """
      INSERT INTO org_members (org_id, user_id, role)
      VALUES (?, ?, ?::org_role)
      ON CONFLICT (org_id, user_id) DO NOTHING
      """;

  private final JdbcOperations jdbc;

  public JdbcMembershipRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional(readOnly = true)
  public boolean userIsMemberOfOrg(UUID userId, long orgId) {
    return jdbc.execute(
        connection ->
            Sql.first(
                    connection,
                    "SELECT EXISTS(SELECT 1 FROM org_members WHERE user_id = ? AND org_id = ?)",
                    row -> row.getBoolean(1),
                    userId,
                    orgId)
                .orElse(false));
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<String> userRoleInOrg(UUID userId, long orgId) {
    return jdbc.execute(
        connection ->
            Sql.first(
                connection,
                "SELECT role::text FROM org_members WHERE user_id = ? AND org_id = ?",
                row -> row.getString(1),
                userId,
                orgId));
  }

  @Override
  @Transactional(readOnly = true)
  public List<Member> listMembersOf(long orgId) {
    return jdbc.execute(
        connection ->
            Sql.list(connection, LIST_MEMBERS, JdbcMembershipRepository::mapMember, orgId));
  }

  @Override
  @Transactional(readOnly = true)
  public int countOwnersOf(long orgId) {
    return jdbc.execute(
        connection ->
            Sql.first(
                    connection,
                    "SELECT COUNT(*) FROM org_members WHERE org_id = ? AND role = 'owner'::org_role",
                    row -> row.getInt(1),
                    orgId)
                .orElse(0));
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<UUID> findPrimaryOwnerOfOrg(long orgId) {
    return jdbc.execute(
        connection ->
            Sql.first(connection, PRIMARY_OWNER, row -> row.getObject(1, UUID.class), orgId));
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Long> findPrimaryOwnedOrg(UUID userId) {
    // OSS conversion (V30+): tier lives on users, not organizations — and a user's orgs all
    // inherit the same user-level tier. The legacy "highest org-plan first" tiebreak collapses
    // to a single dimension, so just pick the earliest-owned org.
    return jdbc.execute(
        connection -> Sql.first(connection, PRIMARY_OWNED_ORG, row -> row.getLong(1), userId));
  }

  @Override
  @Transactional
  public boolean addMember(long orgId, UUID userId, String role) {
    return jdbc.execute(connection -> Sql.update(connection, ADD_MEMBER, orgId, userId, role) > 0);
  }

  @Override
  @Transactional
  public boolean updateRole(long orgId, UUID userId, String role) {
    return jdbc.execute(
        connection ->
            Sql.update(
                    connection,
                    "UPDATE org_members SET role = ?::org_role WHERE org_id = ? AND user_id = ?",
                    role,
                    orgId,
                    userId)
                > 0);
  }

  @Override
  @Transactional
  public boolean removeMember(long orgId, UUID userId) {
    return jdbc.execute(
        connection ->
            Sql.update(
                    connection,
                    "DELETE FROM org_members WHERE org_id = ? AND user_id = ?",
                    orgId,
                    userId)
                > 0);
  }

  private static Member mapMember(ResultSet rs) throws SQLException {
    return new Member(
        UUID.fromString(rs.getString("user_id")),
        rs.getString("email"),
        rs.getString("display_name"),
        rs.getString("role"),
        rs.getTimestamp("added_at").toInstant(),
        rs.getBoolean("pending"));
  }
}

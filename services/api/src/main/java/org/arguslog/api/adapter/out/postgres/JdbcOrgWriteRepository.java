package org.arguslog.api.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.application.OrgUseCase.DuplicateOrgException;
import org.arguslog.api.application.port.OrgWriteRepository;
import org.arguslog.api.domain.Org;

@Singleton
public class JdbcOrgWriteRepository implements OrgWriteRepository {

  private static final String INSERT =
      """
      INSERT INTO organizations (slug, name) VALUES (?, ?)
      ON CONFLICT (slug) DO NOTHING
      RETURNING id, created_at
      """;

  private static final String ADD_MEMBER =
      """
      INSERT INTO org_members (org_id, user_id, role)
      VALUES (?, ?, ?::org_role)
      ON CONFLICT (org_id, user_id) DO NOTHING
      """;

  private static final String FIND_BY_ID =
      """
      SELECT o.id, o.slug, o.name, COALESCE(ou.tier::text, 'regular') AS plan, o.created_at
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
       WHERE o.id = ?
      """;

  private static final String COUNT_OWNED =
      """
      SELECT COUNT(*)::int
        FROM org_members
       WHERE user_id = ?
         AND role = 'owner'::org_role
      """;

  private static final String LIST_FOR_USER =
      """
      SELECT o.id, o.slug, o.name, COALESCE(ou.tier::text, 'regular') AS plan, o.created_at
        FROM organizations o
        JOIN org_members m ON m.org_id = o.id
        LEFT JOIN LATERAL (
          SELECT mm.user_id
            FROM org_members mm
            JOIN users u ON u.id = mm.user_id
           WHERE mm.org_id = o.id AND mm.role = 'owner'::org_role
           ORDER BY CASE u.tier
                      WHEN 'platinum' THEN 4
                      WHEN 'gold'     THEN 3
                      WHEN 'silver'   THEN 2
                      WHEN 'regular'  THEN 1
                      ELSE 0
                    END DESC,
                    mm.added_at ASC
           LIMIT 1
        ) AS owner ON TRUE
        LEFT JOIN users ou ON ou.id = owner.user_id
       WHERE m.user_id = ?
       ORDER BY o.slug ASC
      """;

  private final JdbcOperations jdbc;

  public JdbcOrgWriteRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional
  public Org create(String slug, String name, String planDbValue) {
    // ON CONFLICT DO NOTHING returns zero rows on collision instead of throwing — the surrounding
    // @Transactional in OrgService stays clean (a raised unique-violation would poison the tx with
    // "current transaction is aborted"). We surface a domain-level duplicate exception so the
    // controller can map it to a friendly 409 instead of leaking a 500.
    //
    // V27+: organizations.plan is dropped — billing identity lives on users. The {@code
    // planDbValue} arg is no longer persisted; it's only carried back in the returned Org so the
    // immediate response reflects the creator's effective tier (the row's owners are added in
    // the same transaction by OrgService, so subsequent reads via findById JOIN through them).
    return jdbc.execute(
            connection ->
                Sql.first(
                    connection,
                    INSERT,
                    row ->
                        new Org(
                            row.getLong("id"),
                            slug,
                            name,
                            planDbValue,
                            row.getTimestamp("created_at").toInstant()),
                    slug,
                    name))
        .orElseThrow(
            () ->
                new DuplicateOrgException(
                    "An organization with this name already exists. Please choose a different name."));
  }

  @Override
  @Transactional
  public boolean delete(long orgId) {
    return jdbc.execute(
        connection -> Sql.update(connection, "DELETE FROM organizations WHERE id = ?", orgId) > 0);
  }

  @Override
  @Transactional
  public Optional<Org> rename(long orgId, String name) {
    return jdbc.execute(
        connection -> {
          int updated =
              Sql.update(connection, "UPDATE organizations SET name = ? WHERE id = ?", name, orgId);
          if (updated == 0) return Optional.empty();
          return find(connection, orgId);
        });
  }

  @Override
  @Transactional
  public void addMember(long orgId, UUID userId, String role) {
    jdbc.execute(connection -> Sql.update(connection, ADD_MEMBER, orgId, userId, role));
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Org> findById(long orgId) {
    return jdbc.execute(connection -> find(connection, orgId));
  }

  @Override
  @Transactional(readOnly = true)
  public int countOwnedBy(UUID userId) {
    return jdbc.execute(
        connection -> Sql.first(connection, COUNT_OWNED, row -> row.getInt(1), userId).orElse(0));
  }

  @Override
  @Transactional(readOnly = true)
  public List<Org> listForUser(UUID userId) {
    // Plan column resolved via primary-owner's user.plan (V26+). The user's "My orgs" list and
    // every Org dropdown shows the effective tier regardless of which org was last billed.
    return jdbc.execute(
        connection -> Sql.list(connection, LIST_FOR_USER, JdbcOrgWriteRepository::mapOrg, userId));
  }

  private static Optional<Org> find(Connection connection, long orgId) throws SQLException {
    // V26+: the displayed plan is the org's primary-owner's user.plan, not the legacy o.plan.
    // Without this JOIN, a user's other orgs render their old FREE tier even after a grant
    // hits one of them — the visible bug behind the per-user billing rewrite.
    return Sql.first(connection, FIND_BY_ID, JdbcOrgWriteRepository::mapOrg, orgId);
  }

  private static Org mapOrg(ResultSet rs) throws SQLException {
    return new Org(
        rs.getLong("id"),
        rs.getString("slug"),
        rs.getString("name"),
        rs.getString("plan"),
        rs.getTimestamp("created_at").toInstant());
  }
}

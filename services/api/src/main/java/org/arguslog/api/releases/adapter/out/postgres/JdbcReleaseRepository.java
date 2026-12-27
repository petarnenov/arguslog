package org.arguslog.api.releases.adapter.out.postgres;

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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.releases.application.port.DuplicateReleaseException;
import org.arguslog.api.releases.application.port.ReleaseRepository;
import org.arguslog.api.releases.domain.Release;
import org.arguslog.api.releases.domain.ReleaseInput;
import org.arguslog.api.security.application.port.CurrentOrganization;

@Singleton
public class JdbcReleaseRepository implements ReleaseRepository {

  // Column order shared by every SELECT — kept short so the SQL is readable. The mapper assumes
  // this exact list; if you add a new column, append to BOTH the SELECT list and `mapRow`.
  private static final String SELECT_COLUMNS =
      "id, project_id, version, created_at, released_at, git_sha, git_ref, deploy_stage,"
          + " changelog";

  private static final String UNIQUE_VIOLATION = "23505";

  private final JdbcOperations jdbc;
  private final CurrentOrganization organization;

  public JdbcReleaseRepository(JdbcOperations jdbc, CurrentOrganization organization) {
    this.jdbc = jdbc;
    this.organization = organization;
  }

  @Override
  @Transactional
  public Release create(long projectId, ReleaseInput input) {
    return inOrg(
        "INSERT INTO releases (project_id, version, released_at, git_sha, git_ref,"
            + " deploy_stage, changelog) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING "
            + SELECT_COLUMNS,
        statement -> {
          statement.setLong(1, projectId);
          statement.setString(2, input.version());
          bindReleasedAt(statement, 3, input.releasedAt());
          statement.setString(4, input.gitSha());
          statement.setString(5, input.gitRef());
          statement.setString(6, input.deployStage());
          statement.setString(7, input.changelog());
          return writtenRow(statement).orElseThrow();
        });
  }

  @Override
  @Transactional(readOnly = true)
  public List<Release> listForProject(long projectId) {
    return inOrg(
        "SELECT "
            + SELECT_COLUMNS
            + " FROM releases WHERE project_id = ? ORDER BY created_at DESC, id DESC",
        statement -> {
          statement.setLong(1, projectId);
          return rows(statement);
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Release> find(long projectId, long id) {
    return inOrg(
        "SELECT " + SELECT_COLUMNS + " FROM releases WHERE project_id = ? AND id = ?",
        statement -> {
          statement.setLong(1, projectId);
          statement.setLong(2, id);
          return rows(statement).stream().findFirst();
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Release> findByVersion(long projectId, String version) {
    return inOrg(
        "SELECT " + SELECT_COLUMNS + " FROM releases WHERE project_id = ? AND version = ?",
        statement -> {
          statement.setLong(1, projectId);
          statement.setString(2, version);
          return rows(statement).stream().findFirst();
        });
  }

  @Override
  @Transactional
  public Optional<Release> update(long projectId, long id, ReleaseInput input) {
    // Full PUT semantics — null metadata fields clear the columns. The CLI / UI is expected to
    // re-send the full payload (it has the unchanged values from a prior GET).
    return inOrg(
        "UPDATE releases SET version = ?, released_at = ?, git_sha = ?, git_ref = ?,"
            + " deploy_stage = ?, changelog = ? WHERE project_id = ? AND id = ? RETURNING "
            + SELECT_COLUMNS,
        statement -> {
          statement.setString(1, input.version());
          bindReleasedAt(statement, 2, input.releasedAt());
          statement.setString(3, input.gitSha());
          statement.setString(4, input.gitRef());
          statement.setString(5, input.deployStage());
          statement.setString(6, input.changelog());
          statement.setLong(7, projectId);
          statement.setLong(8, id);
          return writtenRow(statement);
        });
  }

  @Override
  @Transactional
  public boolean delete(long projectId, long id) {
    return inOrg(
        "DELETE FROM releases WHERE project_id = ? AND id = ?",
        statement -> {
          statement.setLong(1, projectId);
          statement.setLong(2, id);
          return statement.executeUpdate() > 0;
        });
  }

  private <T> T inOrg(String sql, SqlWork<T> work) {
    long orgId = organization.require();
    return jdbc.execute(
        connection -> {
          OrgRowSecurity.pin(connection, orgId);
          try (PreparedStatement statement = connection.prepareStatement(sql)) {
            return work.run(statement);
          }
        });
  }

  private static Optional<Release> writtenRow(PreparedStatement statement) throws SQLException {
    try {
      return rows(statement).stream().findFirst();
    } catch (SQLException e) {
      if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
        throw new DuplicateReleaseException(e);
      }
      throw e;
    }
  }

  private static List<Release> rows(PreparedStatement statement) throws SQLException {
    try (ResultSet rs = statement.executeQuery()) {
      List<Release> releases = new ArrayList<>();
      while (rs.next()) {
        releases.add(mapRow(rs));
      }
      return releases;
    }
  }

  private static void bindReleasedAt(PreparedStatement statement, int position, Instant releasedAt)
      throws SQLException {
    if (releasedAt == null) {
      statement.setNull(position, Types.TIMESTAMP_WITH_TIMEZONE);
    } else {
      statement.setObject(position, OffsetDateTime.ofInstant(releasedAt, ZoneOffset.UTC));
    }
  }

  private static Release mapRow(ResultSet rs) throws SQLException {
    Timestamp released = rs.getTimestamp("released_at");
    return new Release(
        rs.getLong("id"),
        rs.getLong("project_id"),
        rs.getString("version"),
        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
        released == null ? null : released.toInstant(),
        rs.getString("git_sha"),
        rs.getString("git_ref"),
        rs.getString("deploy_stage"),
        rs.getString("changelog"));
  }
}

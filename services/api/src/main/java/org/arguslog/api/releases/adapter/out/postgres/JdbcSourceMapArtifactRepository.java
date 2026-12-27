package org.arguslog.api.releases.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.releases.application.port.SourceMapArtifactRepository;
import org.arguslog.api.releases.application.port.SourceMapArtifactWriteRepository;
import org.arguslog.api.releases.domain.SourceMapArtifact;
import org.arguslog.api.security.application.port.CurrentOrganization;

@Singleton
public class JdbcSourceMapArtifactRepository
    implements SourceMapArtifactRepository, SourceMapArtifactWriteRepository {

  private final JdbcOperations jdbc;
  private final CurrentOrganization organization;

  public JdbcSourceMapArtifactRepository(JdbcOperations jdbc, CurrentOrganization organization) {
    this.jdbc = jdbc;
    this.organization = organization;
  }

  @Override
  @Transactional
  public SourceMapArtifact upsert(
      long releaseId, String objectKey, String originalPath, String sha256, long sizeBytes) {
    // Replace-on-conflict so a CLI re-upload after rebuild doesn't accumulate stale rows.
    return inOrg(
        """
        INSERT INTO source_map_artifacts (release_id, r2_key, original_path, sha256, size_bytes)
             VALUES (?, ?, ?, ?, ?)
        ON CONFLICT (release_id, original_path)
            DO UPDATE SET r2_key = EXCLUDED.r2_key,
                          sha256 = EXCLUDED.sha256,
                          size_bytes = EXCLUDED.size_bytes,
                          created_at = NOW()
          RETURNING id, release_id, r2_key, original_path, sha256, size_bytes, created_at
        """,
        statement -> {
          statement.setLong(1, releaseId);
          statement.setString(2, objectKey);
          statement.setString(3, originalPath);
          statement.setString(4, sha256);
          statement.setLong(5, sizeBytes);
          return rows(statement).getFirst();
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<SourceMapArtifact> findUnderRelease(long releaseId, long artifactId) {
    return inOrg(
        """
        SELECT id, release_id, r2_key, original_path, sha256, size_bytes, created_at
          FROM source_map_artifacts
         WHERE release_id = ? AND id = ?
        """,
        statement -> {
          statement.setLong(1, releaseId);
          statement.setLong(2, artifactId);
          return rows(statement).stream().findFirst();
        });
  }

  @Override
  @Transactional
  public boolean delete(long releaseId, long artifactId) {
    return inOrg(
        "DELETE FROM source_map_artifacts WHERE release_id = ? AND id = ?",
        statement -> {
          statement.setLong(1, releaseId);
          statement.setLong(2, artifactId);
          return statement.executeUpdate() > 0;
        });
  }

  @Override
  @Transactional(readOnly = true)
  public List<SourceMapArtifact> listForRelease(long releaseId) {
    return inOrg(
        """
        SELECT id, release_id, r2_key, original_path, sha256, size_bytes, created_at
          FROM source_map_artifacts
         WHERE release_id = ?
         ORDER BY original_path ASC, id ASC
        """,
        statement -> {
          statement.setLong(1, releaseId);
          return rows(statement);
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

  private static List<SourceMapArtifact> rows(PreparedStatement statement) throws SQLException {
    try (ResultSet rs = statement.executeQuery()) {
      List<SourceMapArtifact> artifacts = new ArrayList<>();
      while (rs.next()) {
        artifacts.add(mapRow(rs));
      }
      return artifacts;
    }
  }

  private static SourceMapArtifact mapRow(ResultSet rs) throws SQLException {
    return new SourceMapArtifact(
        rs.getLong("id"),
        rs.getLong("release_id"),
        rs.getString("r2_key"),
        rs.getString("original_path"),
        rs.getString("sha256"),
        rs.getLong("size_bytes"),
        rs.getObject("created_at", OffsetDateTime.class).toInstant());
  }
}

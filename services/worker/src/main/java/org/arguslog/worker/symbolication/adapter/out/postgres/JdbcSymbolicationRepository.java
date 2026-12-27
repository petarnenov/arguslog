package org.arguslog.worker.symbolication.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Optional;
import org.arguslog.worker.symbolication.application.port.SymbolicationRepository;

/**
 * Two-hop join from {@code (project_id, release version, original path) → r2_key}. The api owns RLS
 * on the source tables; the worker writes events for every tenant so we deliberately do NOT pin
 * {@code arguslog.org_id} here — the join already constrains by {@code project_id} which is the
 * security boundary.
 */
@Singleton
public class JdbcSymbolicationRepository implements SymbolicationRepository {

  private static final String SQL =
      """
      SELECT s.release_id, s.r2_key, s.sha256
        FROM source_map_artifacts s
        JOIN releases r ON r.id = s.release_id
       WHERE r.project_id = ? AND r.version = ? AND s.original_path = ?
      """;

  private final JdbcOperations jdbc;

  public JdbcSymbolicationRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<ArtifactRow> findArtifact(
      long projectId, String releaseVersion, String originalPath) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SQL)) {
            statement.setLong(1, projectId);
            statement.setString(2, releaseVersion);
            statement.setString(3, originalPath);
            try (ResultSet rows = statement.executeQuery()) {
              if (!rows.next()) {
                return Optional.empty();
              }
              return Optional.of(
                  new ArtifactRow(
                      rows.getLong("release_id"),
                      rows.getString("r2_key"),
                      rows.getString("sha256")));
            }
          }
        });
  }
}

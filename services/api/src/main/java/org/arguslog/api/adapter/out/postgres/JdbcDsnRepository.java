package org.arguslog.api.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.application.port.DsnRepository;
import org.arguslog.api.application.port.DsnWriteRepository;
import org.arguslog.api.domain.Dsn;

@Singleton
public class JdbcDsnRepository implements DsnRepository, DsnWriteRepository {

  private static final String INSERT =
      "INSERT INTO project_keys (project_id, dsn_public) VALUES (?, ?) "
          + "RETURNING id, active, created_at";

  private static final String LIST_ACTIVE =
      """
      SELECT id, project_id, dsn_public, active, created_at
        FROM project_keys
       WHERE project_id = ?
         AND active = TRUE
       ORDER BY created_at DESC, id DESC
      """;

  private static final String LIST_ALL =
      """
      SELECT id, project_id, dsn_public, active, created_at
        FROM project_keys
       WHERE project_id = ?
       ORDER BY active DESC, created_at DESC, id DESC
      """;

  private static final String FIND =
      """
      SELECT id, project_id, dsn_public, active, created_at
        FROM project_keys
       WHERE project_id = ?
         AND id = ?
      """;

  private static final String DEACTIVATE =
      """
      UPDATE project_keys
         SET active = FALSE
       WHERE id = ?
         AND active = TRUE
       RETURNING id, project_id, dsn_public, active, created_at
      """;

  private final JdbcOperations jdbc;

  public JdbcDsnRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional
  public Dsn create(long projectId, String dsnPublic) {
    return jdbc.execute(
        connection ->
            Sql.first(
                    connection,
                    INSERT,
                    row ->
                        new Dsn(
                            row.getLong("id"),
                            projectId,
                            dsnPublic,
                            row.getBoolean("active"),
                            row.getTimestamp("created_at").toInstant()),
                    projectId,
                    dsnPublic)
                .orElseThrow(() -> new IllegalStateException("INSERT returned no keys")));
  }

  @Override
  @Transactional(readOnly = true)
  public List<Dsn> listForProject(long projectId) {
    return jdbc.execute(
        connection -> Sql.list(connection, LIST_ACTIVE, JdbcDsnRepository::mapRow, projectId));
  }

  @Override
  @Transactional(readOnly = true)
  public List<Dsn> listAllForProject(long projectId) {
    return jdbc.execute(
        connection -> Sql.list(connection, LIST_ALL, JdbcDsnRepository::mapRow, projectId));
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Dsn> findByProjectAndId(long projectId, long keyId) {
    return jdbc.execute(
        connection -> Sql.first(connection, FIND, JdbcDsnRepository::mapRow, projectId, keyId));
  }

  @Override
  @Transactional
  public Optional<Dsn> deactivate(long keyId) {
    return jdbc.execute(
        connection -> Sql.first(connection, DEACTIVATE, JdbcDsnRepository::mapRow, keyId));
  }

  private static Dsn mapRow(ResultSet row) throws SQLException {
    return new Dsn(
        row.getLong("id"),
        row.getLong("project_id"),
        row.getString("dsn_public"),
        row.getBoolean("active"),
        row.getTimestamp("created_at").toInstant());
  }
}

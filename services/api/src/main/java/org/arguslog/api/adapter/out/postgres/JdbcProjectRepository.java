package org.arguslog.api.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.OptionalLong;
import org.arguslog.api.application.port.ProjectRepository;

@Singleton
public class JdbcProjectRepository implements ProjectRepository {

  private final JdbcOperations jdbc;

  public JdbcProjectRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional(readOnly = true)
  public OptionalLong findOrgIdForProject(long projectId) {
    Optional<Long> orgId =
        jdbc.execute(
            connection ->
                Sql.first(
                    connection,
                    "SELECT org_id FROM projects WHERE id = ?",
                    row -> row.getLong(1),
                    projectId));
    return orgId.map(OptionalLong::of).orElseGet(OptionalLong::empty);
  }
}

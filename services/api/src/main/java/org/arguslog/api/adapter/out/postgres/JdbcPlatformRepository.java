package org.arguslog.api.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.arguslog.api.application.port.PlatformRepository;
import org.arguslog.api.domain.Platform;

@Singleton
public class JdbcPlatformRepository implements PlatformRepository {

  private static final String LIST_ENABLED =
      """
      SELECT slug, name, sdk_package, sdk_version, sort_order
        FROM platforms
       WHERE enabled
       ORDER BY sort_order ASC, slug ASC
      """;

  private final JdbcOperations jdbc;

  public JdbcPlatformRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional(readOnly = true)
  public List<Platform> listEnabled() {
    return jdbc.execute(JdbcPlatformRepository::queryEnabled);
  }

  @Override
  @Transactional(readOnly = true)
  public Set<String> enabledSlugs() {
    return jdbc.execute(JdbcPlatformRepository::queryEnabled).stream()
        .map(Platform::slug)
        .collect(Collectors.toUnmodifiableSet());
  }

  private static List<Platform> queryEnabled(Connection connection) throws SQLException {
    return Sql.list(connection, LIST_ENABLED, JdbcPlatformRepository::mapRow);
  }

  private static Platform mapRow(ResultSet rs) throws SQLException {
    return new Platform(
        rs.getString("slug"),
        rs.getString("name"),
        rs.getString("sdk_package"),
        rs.getString("sdk_version"),
        rs.getInt("sort_order"));
  }
}

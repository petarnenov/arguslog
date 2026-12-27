package org.arguslog.ingest.adapter.out.auth;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.arguslog.ingest.application.port.ProjectAuthenticator;

/**
 * Verifies a public DSN against the {@code project_keys} table owned by the api service.
 *
 * <p>Currently only public-only DSNs (where {@code dsn_secret_hash IS NULL}) are accepted —
 * matching Sentry's browser-SDK contract where the public key is the entire credential. Backend
 * SDKs that carry a secret will be added in a follow-up by extending {@link
 * org.arguslog.ingest.application.IngestEventUseCase.Command} with a {@code dsnSecret} field and
 * verifying with argon2.
 *
 * <p>P4 will front this with a Caffeine cache (TTL ~30s) since the lookup runs on every event.
 */
@Singleton
public class PostgresProjectAuthenticator implements ProjectAuthenticator {

  private static final String LOOKUP_SQL =
      """
      SELECT project_id
        FROM project_keys
       WHERE dsn_public = ?
         AND project_id = ?
         AND active = TRUE
         AND dsn_secret_hash IS NULL
      """;

  private final JdbcOperations jdbc;

  public PostgresProjectAuthenticator(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Long> authenticate(long projectId, String dsnPublicKey) {
    if (dsnPublicKey == null || dsnPublicKey.isBlank()) {
      return Optional.empty();
    }
    return jdbc.execute(connection -> lookup(connection, projectId, dsnPublicKey));
  }

  private static Optional<Long> lookup(Connection connection, long projectId, String dsnPublicKey)
      throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(LOOKUP_SQL)) {
      statement.setString(1, dsnPublicKey);
      statement.setLong(2, projectId);
      try (ResultSet rows = statement.executeQuery()) {
        return rows.next() ? Optional.of(rows.getLong(1)) : Optional.empty();
      }
    }
  }
}

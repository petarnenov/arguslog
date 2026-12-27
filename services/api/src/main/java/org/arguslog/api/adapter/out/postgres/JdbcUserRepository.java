package org.arguslog.api.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.application.port.UserRepository;

@Singleton
public class JdbcUserRepository implements UserRepository {

  private static final String INSERT_ON_FIRST_LOGIN =
      """
      INSERT INTO users (id, email, display_name, last_seen_at)
      VALUES (?, ?, ?, NOW())
      ON CONFLICT (id) DO NOTHING
      """;

  private final JdbcOperations jdbc;

  public JdbcUserRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional
  public void upsertFromJwt(UUID id, String email, String displayName) {
    jdbc.execute(
        connection -> {
          // 1. Common path — user already known under this JWT sub. UPDATE-by-PK keeps the row in
          //    sync with whatever Keycloak now reports (email rename, display-name change).
          //    Survives the case where Keycloak admin rewrites the user's email between sessions,
          //    since we don't depend on email-stability to identify them.
          int updated =
              Sql.update(
                  connection,
                  "UPDATE users SET email = ?, display_name = ?, last_seen_at = NOW() WHERE id = ?",
                  email,
                  displayName,
                  id);
          if (updated == 0) {
            adoptOrInsert(connection, id, email, displayName);
          }
          return null;
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<UUID> findIdByEmail(String email) {
    return jdbc.execute(
        connection ->
            Sql.first(
                connection,
                "SELECT id::text FROM users WHERE email = ?",
                row -> UUID.fromString(row.getString(1)),
                email));
  }

  @Override
  @Transactional
  public UUID createPlaceholder(String email) {
    UUID id = UUID.randomUUID();
    // No last_seen_at — placeholder hasn't logged in yet. display_name stays null until
    // upsertFromJwt realigns this row on first login.
    jdbc.execute(
        connection ->
            Sql.update(
                connection,
                "INSERT INTO users (id, email, display_name, last_seen_at) VALUES (?, ?, NULL, NULL)",
                id,
                email));
    return id;
  }

  private static void adoptOrInsert(
      Connection connection, UUID id, String email, String displayName) throws SQLException {
    // 2. No row for this sub. If a stale row exists for this email (Keycloak realm was reseeded
    //    and the sub rotated, OR a placeholder was pre-created by an org invite), realign its id
    //    to the new sub. V6's ON UPDATE CASCADE on org_members / project_members /
    //    personal_access_tokens carries the memberships over so the user keeps their orgs.
    List<UUID> staleIds =
        Sql.list(
            connection,
            "SELECT id FROM users WHERE email = ? AND id <> ?",
            row -> row.getObject(1, UUID.class),
            email,
            id);
    if (!staleIds.isEmpty()) {
      Sql.update(
          connection,
          "UPDATE users SET id = ?, display_name = ?, last_seen_at = NOW() WHERE email = ?",
          id,
          displayName,
          email);
      return;
    }

    // 3. Genuinely first-time login. INSERT with ON CONFLICT (id) DO NOTHING in case a concurrent
    //    request beats us to it (cheap insurance — the matching row will be picked up next call).
    Sql.update(connection, INSERT_ON_FIRST_LOGIN, id, email, displayName);
  }
}

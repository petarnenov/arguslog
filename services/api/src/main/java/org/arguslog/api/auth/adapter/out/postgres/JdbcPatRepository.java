package org.arguslog.api.auth.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.arguslog.api.auth.application.port.PatRepository;
import org.arguslog.api.auth.domain.PersonalAccessToken;
import org.arguslog.api.security.domain.PatScope;

@Singleton
public class JdbcPatRepository implements PatRepository {

  private static final String INSERT =
      """
      INSERT INTO personal_access_tokens
          (user_id, name, prefix, token_hash, expires_at, scopes)
      VALUES (?, ?, ?, ?, ?, ?)
      RETURNING id, user_id, name, prefix, expires_at, last_used_at, created_at, scopes
      """;

  private static final String LIST =
      """
      SELECT id, user_id, name, prefix, expires_at, last_used_at, created_at, scopes
        FROM personal_access_tokens
       WHERE user_id = ?
       ORDER BY created_at DESC, id DESC
      """;

  private static final String FIND_BY_PREFIX =
      """
      SELECT id, user_id, name, prefix, expires_at, last_used_at, created_at, scopes,
             token_hash
        FROM personal_access_tokens
       WHERE prefix = ?
      """;

  private final JdbcOperations jdbc;

  public JdbcPatRepository(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional
  public PersonalAccessToken create(
      UUID userId,
      String name,
      String prefix,
      String tokenHash,
      Instant expiresAt,
      Set<PatScope> scopes) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement ps = connection.prepareStatement(INSERT)) {
            ps.setObject(1, userId);
            ps.setString(2, name);
            ps.setString(3, prefix);
            ps.setString(4, tokenHash);
            if (expiresAt == null) {
              ps.setNull(5, Types.TIMESTAMP_WITH_TIMEZONE);
            } else {
              ps.setTimestamp(5, Timestamp.from(expiresAt));
            }
            setScopes(connection, ps, scopes);
            try (ResultSet rs = ps.executeQuery()) {
              rs.next();
              return mapToken(rs);
            }
          }
        });
  }

  @Override
  @Transactional(readOnly = true)
  public List<PersonalAccessToken> listForUser(UUID userId) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement ps = connection.prepareStatement(LIST)) {
            ps.setObject(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
              List<PersonalAccessToken> tokens = new ArrayList<>();
              while (rs.next()) {
                tokens.add(mapToken(rs));
              }
              return tokens;
            }
          }
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<PatRow> findByPrefix(String prefix) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement ps = connection.prepareStatement(FIND_BY_PREFIX)) {
            ps.setString(1, prefix);
            try (ResultSet rs = ps.executeQuery()) {
              return rs.next()
                  ? Optional.of(new PatRow(mapToken(rs), rs.getString("token_hash")))
                  : Optional.empty();
            }
          }
        });
  }

  @Override
  @Transactional
  public void recordUsage(long id, Instant when) {
    jdbc.execute(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "UPDATE personal_access_tokens SET last_used_at = ? WHERE id = ?")) {
            ps.setTimestamp(1, Timestamp.from(when));
            ps.setLong(2, id);
            return ps.executeUpdate();
          }
        });
  }

  @Override
  @Transactional
  public boolean deleteForUser(UUID userId, long id) {
    return jdbc.execute(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "DELETE FROM personal_access_tokens WHERE user_id = ? AND id = ?")) {
            ps.setObject(1, userId);
            ps.setLong(2, id);
            return ps.executeUpdate() > 0;
          }
        });
  }

  private static void setScopes(Connection connection, PreparedStatement ps, Set<PatScope> scopes)
      throws SQLException {
    if (scopes == null || scopes.isEmpty()) {
      ps.setNull(6, Types.ARRAY);
    } else {
      ps.setArray(
          6,
          connection.createArrayOf(
              "text", scopes.stream().map(PatScope::wire).toArray(String[]::new)));
    }
  }

  private static PersonalAccessToken mapToken(ResultSet rs) throws SQLException {
    Timestamp expires = rs.getTimestamp("expires_at");
    Timestamp lastUsed = rs.getTimestamp("last_used_at");
    return new PersonalAccessToken(
        rs.getLong("id"),
        (UUID) rs.getObject("user_id"),
        rs.getString("name"),
        rs.getString("prefix").trim(),
        expires == null ? null : expires.toInstant(),
        lastUsed == null ? null : lastUsed.toInstant(),
        rs.getTimestamp("created_at").toInstant(),
        readScopes(rs));
  }

  private static Set<PatScope> readScopes(ResultSet rs) throws SQLException {
    Array array = rs.getArray("scopes");
    if (array == null) return null;
    String[] raw = (String[]) array.getArray();
    if (raw.length == 0) return null;
    Set<PatScope> out = new LinkedHashSet<>(raw.length);
    for (String wire : raw) {
      try {
        out.add(PatScope.fromWire(wire));
      } catch (IllegalArgumentException ignored) {
        // Unknown wire → skip. Likely a scope removed in a later refactor; treat the row as
        // not granting that scope rather than blowing up the request.
      }
    }
    return out.isEmpty() ? null : out;
  }
}

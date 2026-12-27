package org.arguslog.worker.alert.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import jakarta.inject.Singleton;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.arguslog.crypto.SecretCipher;
import org.arguslog.worker.alert.application.port.AlertDestinationRepository;
import org.arguslog.worker.alert.domain.AlertDestination;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads {@code alert_destinations} rows by id and decrypts the per-destination config inline. Rows
 * that fail to decrypt (rotated key, corrupted ciphertext) are dropped with a warn — losing one
 * destination shouldn't block the rest of the fan-out.
 */
@Singleton
public class JdbcAlertDestinationRepository implements AlertDestinationRepository {

  private static final Logger log = LoggerFactory.getLogger(JdbcAlertDestinationRepository.class);

  private static final String SELECT_BY_IDS_SQL =
      """
      SELECT id, org_id, kind::text AS kind_text, name, config_encrypted, enabled
        FROM alert_destinations
       WHERE id IN (%s)
         AND enabled
      """;

  private final JdbcOperations jdbc;
  private final SecretCipher cipher;

  public JdbcAlertDestinationRepository(JdbcOperations jdbc, SecretCipher cipher) {
    this.jdbc = jdbc;
    this.cipher = cipher;
  }

  @Override
  public List<AlertDestination> findAllById(List<Long> ids) {
    if (ids == null || ids.isEmpty()) return List.of();
    Map<Long, AlertDestination> indexed = load(ids);
    // Preserve the input order so observers see deterministic dispatch ordering.
    List<AlertDestination> ordered = new ArrayList<>(ids.size());
    for (long id : ids) {
      AlertDestination d = indexed.get(id);
      if (d != null) ordered.add(d);
    }
    return ordered;
  }

  private Map<Long, AlertDestination> load(List<Long> ids) {
    String placeholders = String.join(", ", Collections.nCopies(ids.size(), "?"));
    return jdbc.execute(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(SELECT_BY_IDS_SQL.formatted(placeholders))) {
            for (int i = 0; i < ids.size(); i++) {
              statement.setLong(i + 1, ids.get(i));
            }
            try (ResultSet rows = statement.executeQuery()) {
              Map<Long, AlertDestination> indexed = new HashMap<>();
              while (rows.next()) {
                decode(rows).ifPresent(d -> indexed.put(d.id(), d));
              }
              return indexed;
            }
          }
        });
  }

  private Optional<AlertDestination> decode(ResultSet rows) throws SQLException {
    long id = rows.getLong("id");
    AlertDestination.Kind kind;
    try {
      kind = AlertDestination.Kind.valueOf(rows.getString("kind_text").toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      log.warn("destination {} has unknown kind {}; skipping", id, rows.getString("kind_text"));
      return Optional.empty();
    }
    String configJson;
    try {
      byte[] decrypted = cipher.decrypt(rows.getBytes("config_encrypted"));
      configJson = new String(decrypted, StandardCharsets.UTF_8);
    } catch (RuntimeException e) {
      log.warn("destination {} ciphertext failed to decrypt: {}", id, e.getMessage());
      return Optional.empty();
    }
    return Optional.of(
        new AlertDestination(
            id,
            rows.getLong("org_id"),
            kind,
            rows.getString("name"),
            configJson,
            rows.getBoolean("enabled")));
  }
}

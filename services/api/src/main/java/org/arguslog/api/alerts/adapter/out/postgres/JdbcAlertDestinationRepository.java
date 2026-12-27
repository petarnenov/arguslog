package org.arguslog.api.alerts.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.ConnectionCallback;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.alerts.application.AlertDestinationUseCase.DuplicateDestinationException;
import org.arguslog.api.alerts.application.port.AlertDestinationRepository;
import org.arguslog.api.alerts.application.port.AlertDestinationWriteRepository;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.alerts.domain.DestinationKind;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.arguslog.crypto.SecretCipher;

@Singleton
public class JdbcAlertDestinationRepository
    implements AlertDestinationRepository, AlertDestinationWriteRepository {

  private final JdbcOperations jdbc;
  private final SecretCipher cipher;
  private final CurrentOrganization organization;

  public JdbcAlertDestinationRepository(
      JdbcOperations jdbc, SecretCipher cipher, CurrentOrganization organization) {
    this.jdbc = jdbc;
    this.cipher = cipher;
    this.organization = organization;
  }

  @Override
  @Transactional
  public AlertDestination create(long orgId, DestinationKind kind, String name, String configJson) {
    byte[] encrypted = cipher.encrypt(configJson.getBytes(StandardCharsets.UTF_8));
    // ON CONFLICT DO NOTHING turns an (org_id, name) collision into a 409 instead of a 500.
    return pinned(
            connection -> {
              try (PreparedStatement ps =
                  connection.prepareStatement(
                      """
                      INSERT INTO alert_destinations (org_id, kind, name, config_encrypted)
                           VALUES (?, ?::destination_kind, ?, ?)
                      ON CONFLICT (org_id, name) DO NOTHING
                        RETURNING id, org_id, kind::text, name, config_encrypted, enabled, created_at
                      """)) {
                ps.setLong(1, orgId);
                ps.setString(2, kind.dbValue());
                ps.setString(3, name);
                ps.setBytes(4, encrypted);
                return first(ps);
              }
            })
        .orElseThrow(
            () ->
                new DuplicateDestinationException(
                    "A destination named '" + name + "' already exists in this organization."));
  }

  @Override
  @Transactional(readOnly = true)
  public List<AlertDestination> listForOrg(long orgId) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  """
                  SELECT id, org_id, kind::text, name, config_encrypted, enabled, created_at
                    FROM alert_destinations
                   WHERE org_id = ?
                   ORDER BY created_at DESC, id DESC
                  """)) {
            ps.setLong(1, orgId);
            try (ResultSet rs = ps.executeQuery()) {
              List<AlertDestination> destinations = new ArrayList<>();
              while (rs.next()) {
                destinations.add(mapRow(rs));
              }
              return destinations;
            }
          }
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<AlertDestination> find(long orgId, long id) {
    return pinned(connection -> select(connection, orgId, id));
  }

  @Override
  @Transactional
  public Optional<AlertDestination> update(long orgId, long id, String name, String configJson) {
    byte[] encrypted = cipher.encrypt(configJson.getBytes(StandardCharsets.UTF_8));
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  """
                  UPDATE alert_destinations
                     SET name = ?, config_encrypted = ?
                   WHERE org_id = ? AND id = ?
                  """)) {
            ps.setString(1, name);
            ps.setBytes(2, encrypted);
            ps.setLong(3, orgId);
            ps.setLong(4, id);
            return ps.executeUpdate() == 0 ? Optional.empty() : select(connection, orgId, id);
          }
        });
  }

  @Override
  @Transactional
  public Optional<AlertDestination> setEnabled(long orgId, long id, boolean enabled) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "UPDATE alert_destinations SET enabled = ? WHERE org_id = ? AND id = ?")) {
            ps.setBoolean(1, enabled);
            ps.setLong(2, orgId);
            ps.setLong(3, id);
            return ps.executeUpdate() == 0 ? Optional.empty() : select(connection, orgId, id);
          }
        });
  }

  @Override
  @Transactional
  public boolean delete(long orgId, long id) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "DELETE FROM alert_destinations WHERE org_id = ? AND id = ?")) {
            ps.setLong(1, orgId);
            ps.setLong(2, id);
            return ps.executeUpdate() > 0;
          }
        });
  }

  private Optional<AlertDestination> select(Connection connection, long orgId, long id)
      throws SQLException {
    try (PreparedStatement ps =
        connection.prepareStatement(
            """
            SELECT id, org_id, kind::text, name, config_encrypted, enabled, created_at
              FROM alert_destinations
             WHERE org_id = ? AND id = ?
            """)) {
      ps.setLong(1, orgId);
      ps.setLong(2, id);
      return first(ps);
    }
  }

  private Optional<AlertDestination> first(PreparedStatement query) throws SQLException {
    try (ResultSet rs = query.executeQuery()) {
      return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
    }
  }

  /** Runs the work on the transaction's connection with the organization set for RLS. */
  private <R> R pinned(ConnectionCallback<R> work) {
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          return work.call(connection);
        });
  }

  private void pinOrganization(Connection connection) throws SQLException {
    try (PreparedStatement pin =
        connection.prepareStatement("SELECT set_config('arguslog.org_id', ?, true)")) {
      pin.setString(1, String.valueOf(organization.require()));
      pin.execute();
    }
  }

  private AlertDestination mapRow(ResultSet rs) throws SQLException {
    byte[] encrypted = rs.getBytes("config_encrypted");
    String configJson = new String(cipher.decrypt(encrypted), StandardCharsets.UTF_8);
    return new AlertDestination(
        rs.getLong("id"),
        rs.getLong("org_id"),
        DestinationKind.fromString(rs.getString("kind")),
        rs.getString("name"),
        configJson,
        rs.getBoolean("enabled"),
        rs.getTimestamp("created_at").toInstant());
  }
}

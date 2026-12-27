package org.arguslog.api.slack.adapter.out.postgres;

import io.micronaut.context.annotation.Requires;
import io.micronaut.data.jdbc.runtime.ConnectionCallback;
import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.arguslog.api.slack.application.port.SlackWorkspaceRepository;
import org.arguslog.api.slack.application.port.SlackWorkspaceWriteRepository;
import org.arguslog.api.slack.domain.SlackWorkspace;
import org.arguslog.crypto.SecretCipher;
import org.jspecify.annotations.Nullable;

/** Present unless {@code arguslog.slack.enabled} is false, like the rest of the Slack stack. */
@Singleton
@Requires(property = "arguslog.slack.enabled", value = "true", defaultValue = "true")
public class JdbcSlackWorkspaceRepository
    implements SlackWorkspaceRepository, SlackWorkspaceWriteRepository {

  private static final String COLUMNS =
      """
      id, slack_team_id, slack_team_name, install_token_encrypted, org_id,
      default_project_id, installed_by_user_id, installed_at, deactivated_at,
      webhook_url_encrypted, webhook_channel
      """;

  private final JdbcOperations jdbc;
  private final SecretCipher cipher;
  private final CurrentOrganization organization;

  public JdbcSlackWorkspaceRepository(
      JdbcOperations jdbc, SecretCipher cipher, CurrentOrganization organization) {
    this.jdbc = jdbc;
    this.cipher = cipher;
    this.organization = organization;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<SlackWorkspace> findActiveByTeamId(String slackTeamId) {
    // No RLS pin: the Slack dispatcher discovers the org from the result of this query, so pinning
    // here would be circular. slack_team_id is unique and the caller scopes every subsequent action
    // to the row's org_id.
    return jdbc.execute(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "SELECT "
                      + COLUMNS
                      + " FROM slack_workspaces"
                      + " WHERE slack_team_id = ? AND deactivated_at IS NULL")) {
            ps.setString(1, slackTeamId);
            return first(ps);
          }
        });
  }

  @Override
  @Transactional(readOnly = true)
  public List<SlackWorkspace> listForOrg(long orgId) {
    return pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "SELECT "
                      + COLUMNS
                      + " FROM slack_workspaces"
                      + " WHERE org_id = ?"
                      + " ORDER BY installed_at DESC, id DESC")) {
            ps.setLong(1, orgId);
            try (ResultSet rs = ps.executeQuery()) {
              List<SlackWorkspace> workspaces = new ArrayList<>();
              while (rs.next()) {
                workspaces.add(mapRow(rs));
              }
              return workspaces;
            }
          }
        });
  }

  @Override
  @Transactional
  public SlackWorkspace upsert(
      String slackTeamId,
      String slackTeamName,
      String installToken,
      long orgId,
      Long defaultProjectId,
      UUID installedByUserId,
      String webhookUrl,
      String webhookChannel) {
    String encrypted = encryptToBase64(installToken);
    String webhookEncrypted = webhookUrl == null ? null : encryptToBase64(webhookUrl);
    return jdbc.execute(
            connection -> {
              try (PreparedStatement ps =
                  connection.prepareStatement(
                      """
                      INSERT INTO slack_workspaces (slack_team_id, slack_team_name,
                                                    install_token_encrypted, org_id,
                                                    default_project_id, installed_by_user_id,
                                                    webhook_url_encrypted, webhook_channel)
                           VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                      ON CONFLICT (slack_team_id)
                          DO UPDATE SET slack_team_name         = EXCLUDED.slack_team_name,
                                        install_token_encrypted = EXCLUDED.install_token_encrypted,
                                        org_id                  = EXCLUDED.org_id,
                                        default_project_id      = EXCLUDED.default_project_id,
                                        installed_by_user_id    = EXCLUDED.installed_by_user_id,
                                        webhook_url_encrypted   = EXCLUDED.webhook_url_encrypted,
                                        webhook_channel         = EXCLUDED.webhook_channel,
                                        installed_at            = NOW(),
                                        deactivated_at          = NULL
                        RETURNING \
                      """
                          + COLUMNS)) {
                ps.setString(1, slackTeamId);
                ps.setString(2, slackTeamName);
                ps.setString(3, encrypted);
                ps.setLong(4, orgId);
                setNullableLong(ps, 5, defaultProjectId);
                ps.setObject(6, installedByUserId);
                ps.setString(7, webhookEncrypted);
                ps.setString(8, webhookChannel);
                return first(ps);
              }
            })
        .orElseThrow(() -> new IllegalStateException("slack workspace UPSERT returned no row"));
  }

  private String encryptToBase64(String plaintext) {
    return Base64.getEncoder()
        .encodeToString(cipher.encrypt(plaintext.getBytes(StandardCharsets.UTF_8)));
  }

  @Override
  @Transactional
  public void deactivate(long workspaceId) {
    // The RLS pin keeps a caller in org A from updating a row of org B by guessing an id. The OAuth
    // callback only upserts, so every caller of this method runs as an organization.
    pinned(
        connection -> {
          try (PreparedStatement ps =
              connection.prepareStatement(
                  "UPDATE slack_workspaces SET deactivated_at = NOW()"
                      + " WHERE id = ? AND deactivated_at IS NULL")) {
            ps.setLong(1, workspaceId);
            return ps.executeUpdate();
          }
        });
  }

  @Override
  @Transactional
  public SlackWorkspace setDefaultProject(long workspaceId, Long defaultProjectId) {
    // Same RLS pin as deactivate(). Callers verify ownership through listForOrg first.
    return pinned(
            connection -> {
              try (PreparedStatement ps =
                  connection.prepareStatement(
                      "UPDATE slack_workspaces SET default_project_id = ?"
                          + " WHERE id = ? RETURNING "
                          + COLUMNS)) {
                setNullableLong(ps, 1, defaultProjectId);
                ps.setLong(2, workspaceId);
                return first(ps);
              }
            })
        .orElseThrow(
            () -> new IllegalStateException("no slack workspace to update: " + workspaceId));
  }

  private Optional<SlackWorkspace> first(PreparedStatement query) throws SQLException {
    try (ResultSet rs = query.executeQuery()) {
      return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
    }
  }

  private static void setNullableLong(PreparedStatement ps, int index, @Nullable Long value)
      throws SQLException {
    if (value == null) {
      ps.setNull(index, Types.BIGINT);
    } else {
      ps.setLong(index, value);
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

  private SlackWorkspace mapRow(ResultSet rs) throws SQLException {
    byte[] encrypted = Base64.getDecoder().decode(rs.getString("install_token_encrypted"));
    String token = new String(cipher.decrypt(encrypted), StandardCharsets.UTF_8);
    Object installedBy = rs.getObject("installed_by_user_id");
    UUID installedByUuid = installedBy instanceof UUID u ? u : null;
    long defaultProjectRaw = rs.getLong("default_project_id");
    Long defaultProject = rs.wasNull() ? null : defaultProjectRaw;
    Timestamp deactivatedAt = rs.getTimestamp("deactivated_at");
    String webhookEncrypted = rs.getString("webhook_url_encrypted");
    String webhookUrl = null;
    if (webhookEncrypted != null) {
      webhookUrl =
          new String(
              cipher.decrypt(Base64.getDecoder().decode(webhookEncrypted)), StandardCharsets.UTF_8);
    }
    return new SlackWorkspace(
        rs.getLong("id"),
        rs.getString("slack_team_id"),
        rs.getString("slack_team_name"),
        token,
        rs.getLong("org_id"),
        defaultProject,
        installedByUuid,
        rs.getTimestamp("installed_at").toInstant(),
        deactivatedAt == null ? null : deactivatedAt.toInstant(),
        webhookUrl,
        rs.getString("webhook_channel"));
  }
}

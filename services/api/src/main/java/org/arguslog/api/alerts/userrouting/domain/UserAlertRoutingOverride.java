package org.arguslog.api.alerts.userrouting.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * One destination a user has bolted onto the default fanout for issues assigned to them. {@code
 * projectId == null} means "any project in this org"; otherwise the override only fires for issues
 * in that specific project. The dispatcher unions both scopes when resolving routing for an
 * assignee.
 *
 * <p>{@code mode} controls whether the override augments or supplants the rule's default
 * destinations. {@link Mode#ADDITIVE ADDITIVE} is the safe default (team channel still fires,
 * personal DM also fires); {@link Mode#REPLACE REPLACE} drops the rule defaults for this user —
 * useful when a user routes assignments to a personal DM and explicitly does NOT want the duplicate
 * ping in the team channel. Replace semantics apply per assignee: non-assignees on the team channel
 * still see all alerts as before.
 */
public record UserAlertRoutingOverride(
    long id,
    long orgId,
    UUID userId,
    Long projectId,
    long destinationId,
    Mode mode,
    Instant createdAt) {

  public enum Mode {
    ADDITIVE,
    REPLACE;

    /** Wire / DB value — lower-case to match the CHECK constraint in V43. */
    public String dbValue() {
      return name().toLowerCase();
    }

    public static Mode fromString(String raw) {
      if (raw == null || raw.isBlank()) return ADDITIVE;
      return switch (raw.trim().toLowerCase()) {
        case "additive" -> ADDITIVE;
        case "replace" -> REPLACE;
        default ->
            throw new IllegalArgumentException("unknown user_alert_routing_overrides.mode: " + raw);
      };
    }
  }
}

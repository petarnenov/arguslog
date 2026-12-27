package org.arguslog.worker.alert.application.port;

import java.util.List;
import java.util.UUID;

/**
 * Worker-side read of {@code user_alert_routing_overrides}. When an issue has an assignee, the
 * dispatcher looks up the destinations that assignee personally bolted onto the fanout (project-
 * scoped + org-wide) and merges them into the rule's default destination list per the row's {@link
 * Mode}.
 *
 * <p>Returns {@code (destination_id, mode)} pairs only; the existing {@link
 * AlertDestinationRepository} does the encrypted-config load + decrypt so we keep one code path for
 * that.
 */
public interface UserAlertRoutingLookup {

  /**
   * Destination ids + per-row mode for this assignee that apply at (project_id OR NULL). Order is
   * unspecified; the dispatcher de-dupes against the rule default before calling the underlying
   * destination repository, so duplicates are tolerated here.
   */
  List<OverrideRow> findOverridesForAssignee(long orgId, UUID userId, long projectId);

  enum Mode {
    ADDITIVE,
    REPLACE;

    public static Mode fromString(String raw) {
      if (raw == null) return ADDITIVE;
      return switch (raw.trim().toLowerCase()) {
        case "replace" -> REPLACE;
        default -> ADDITIVE;
      };
    }
  }

  record OverrideRow(long destinationId, Mode mode) {}
}

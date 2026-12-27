package org.arguslog.worker.alert.application.port;

import java.util.Optional;
import java.util.UUID;
import org.arguslog.worker.event.domain.PersistedEvent;

/**
 * Resolves the human-readable bits a renderer needs (org/project slug, issue title) so the worker
 * doesn't have to plumb them through {@code PersistedEvent} (kept lean for the hot path). Also
 * surfaces the numeric {@code orgId} and the optional {@code assigneeUserId} the dispatcher needs
 * to look up per-user routing overrides.
 */
public interface AlertContextResolver {

  Optional<Resolved> resolve(PersistedEvent event);

  /**
   * @param assigneeUserId {@code null} when the issue is unassigned; the dispatcher uses this as a
   *     short-circuit (no assignee → skip per-user override lookup entirely).
   */
  record Resolved(
      long orgId, String orgSlug, String projectSlug, String issueTitle, UUID assigneeUserId) {}
}

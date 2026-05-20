package org.arguslog.api.alerts.userrouting.application.port;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;

/**
 * Read/write port for {@code user_alert_routing_overrides}. The API-side caller is always a "manage
 * my own routing" path, so every method scopes by {@code (orgId, userId)}. The dispatcher (worker)
 * has its own separate read port.
 */
public interface UserAlertRoutingRepository {

  List<UserAlertRoutingOverride> listForUser(long orgId, UUID userId);

  Optional<UserAlertRoutingOverride> find(long orgId, UUID userId, long id);

  /**
   * Idempotent insert. If the same (org, user, project, destination) tuple already exists, the
   * row's {@code mode} is updated to the requested value (so flipping additive ↔ replace is a
   * single upsert from the caller's POV).
   */
  UserAlertRoutingOverride upsert(
      long orgId, UUID userId, Long projectId, long destinationId, Mode mode);

  /**
   * In-place edit of an existing row by id. Lets the user move an override to a different scope /
   * destination / mode without churning the row id (so the dashboard's row keys stay stable). The
   * caller is expected to have validated that the new destination belongs to the same org.
   *
   * <p>Returns empty when no row matches {@code (orgId, userId, id)} — caller maps to 404. Throws
   * {@link DuplicateRowException} when the new tuple collides with another row owned by the same
   * user (UNIQUE constraint) — caller maps to 409.
   */
  Optional<UserAlertRoutingOverride> update(
      long orgId, UUID userId, long id, Long projectId, long destinationId, Mode mode);

  /** Thrown by {@link #update} when the new tuple duplicates another existing row for this user. */
  class DuplicateRowException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public DuplicateRowException(String message) {
      super(message);
    }
  }

  boolean delete(long orgId, UUID userId, long id);
}

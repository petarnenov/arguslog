package org.arguslog.api.alerts.userrouting.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.alerts.application.port.AlertDestinationRepository;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.alerts.userrouting.application.port.UserAlertRoutingRepository;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read/write for an authenticated user's own routing overrides inside one org. {@code create}
 * verifies the destination is in the same org before persisting — without this the unique-by-id FK
 * would still hold, but a stale destination id from another org could leak through (caller is on
 * the same org-guarded route, so we treat the mismatch as "not found").
 */
@Service
public class UserAlertRoutingService {

  private final UserAlertRoutingRepository routing;
  private final AlertDestinationRepository destinations;

  public UserAlertRoutingService(
      UserAlertRoutingRepository routing, AlertDestinationRepository destinations) {
    this.routing = routing;
    this.destinations = destinations;
  }

  @Transactional(readOnly = true)
  public List<UserAlertRoutingOverride> listMine(long orgId, UUID userId) {
    return routing.listForUser(orgId, userId);
  }

  @Transactional
  public UserAlertRoutingOverride create(
      long orgId, UUID userId, Long projectId, long destinationId, Mode mode) {
    Optional<AlertDestination> dest = destinations.find(orgId, destinationId);
    if (dest.isEmpty()) {
      throw new UnknownDestinationException(destinationId);
    }
    return routing.upsert(orgId, userId, projectId, destinationId, mode);
  }

  @Transactional
  public Optional<UserAlertRoutingOverride> update(
      long orgId, UUID userId, long id, Long projectId, long destinationId, Mode mode) {
    Optional<AlertDestination> dest = destinations.find(orgId, destinationId);
    if (dest.isEmpty()) {
      throw new UnknownDestinationException(destinationId);
    }
    return routing.update(orgId, userId, id, projectId, destinationId, mode);
  }

  @Transactional
  public boolean delete(long orgId, UUID userId, long id) {
    return routing.delete(orgId, userId, id);
  }

  /** Thrown when a caller references a destination that doesn't exist in their org. */
  public static class UnknownDestinationException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final long destinationId;

    public UnknownDestinationException(long destinationId) {
      super("destination " + destinationId + " not found in this organization");
      this.destinationId = destinationId;
    }

    public long destinationId() {
      return destinationId;
    }
  }
}

package org.arguslog.api.security.application.port;

import java.util.Optional;
import java.util.UUID;

/** Who is calling. */
public interface CurrentActor {

  /** Empty outside an authenticated request. */
  Optional<Actor> current();

  /**
   * @throws IllegalStateException without an authenticated caller, which means a route that needs
   *     one was left public
   */
  default UUID userId() {
    return current()
        .map(Actor::userId)
        .orElseThrow(() -> new IllegalStateException("No authenticated caller"));
  }
}

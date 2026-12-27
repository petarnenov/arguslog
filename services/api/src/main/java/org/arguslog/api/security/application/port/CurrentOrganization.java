package org.arguslog.api.security.application.port;

import java.util.OptionalLong;
import java.util.function.Supplier;

/** The organization whose rows the current unit of work may see. */
public interface CurrentOrganization {

  OptionalLong id();

  /**
   * @throws IllegalStateException when no organization is in scope
   */
  default long require() {
    return id().orElseThrow(
            () ->
                new IllegalStateException(
                    "No organization in scope — RLS-sensitive query attempted outside a guarded"
                        + " request"));
  }

  /** Runs the work with the organization in scope and restores the previous scope afterwards. */
  <T> T runAs(long orgId, Supplier<T> work);
}

package org.arguslog.ingest.adapter.out.quota;

import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;
import org.arguslog.ingest.application.port.QuotaEnforcer;

/**
 * Bypass-all enforcer used in two situations:
 *
 * <ul>
 *   <li>Local dev where you want to fire 1000s of events without minding the cap — toggle with
 *       {@code arguslog.ingest.quota.bypass=true}.
 *   <li>Tests that need a deterministic ALLOW without spinning up Postgres / Bucket4j.
 * </ul>
 *
 * <p>Off by default — production uses {@link RealQuotaEnforcer}.
 */
@Singleton
@Requires(property = "arguslog.ingest.quota.bypass", value = "true")
public class AllowAllQuotaEnforcer implements QuotaEnforcer {

  @Override
  public Decision tryConsume(long projectId) {
    return Decision.ALLOW;
  }
}

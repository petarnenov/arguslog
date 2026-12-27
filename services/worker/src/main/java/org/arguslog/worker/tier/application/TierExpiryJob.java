package org.arguslog.worker.tier.application;

import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.arguslog.worker.scheduling.application.port.JobLock;

/**
 * Cron entry point for the tier downgrade pass. Default cadence (04:00 UTC) intentionally sits an
 * hour after the retention job at 03:00 so neither one is racing the other for connection-pool
 * slots on a small database.
 */
@Singleton
public class TierExpiryJob {

  private static final String LOCK_NAME = "tier-expiry";

  private final TierExpiryService service;
  private final JobLock lock;

  public TierExpiryJob(TierExpiryService service, JobLock lock) {
    this.service = service;
    this.lock = lock;
  }

  @Scheduled(cron = "${arguslog.tier.expiry-cron:`0 0 4 * * *`}", zoneId = "UTC")
  public void run() {
    lock.runExclusively(LOCK_NAME, service::runOnce);
  }
}

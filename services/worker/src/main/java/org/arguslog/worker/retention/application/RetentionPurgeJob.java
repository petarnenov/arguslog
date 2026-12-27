package org.arguslog.worker.retention.application;

import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.arguslog.worker.scheduling.application.port.JobLock;

/**
 * Cron entry point for the retention purge. Cadence comes from {@code arguslog.retention.cron}
 * (default: 03:00 UTC daily) so ops can shift it without a redeploy.
 *
 * <p>Kept thin on purpose — the job class only delegates so {@link RetentionPurgeService} stays
 * unit-testable without dragging in scheduling.
 */
@Singleton
public class RetentionPurgeJob {

  private static final String LOCK_NAME = "retention-purge";

  private final RetentionPurgeService service;
  private final JobLock lock;

  public RetentionPurgeJob(RetentionPurgeService service, JobLock lock) {
    this.service = service;
    this.lock = lock;
  }

  @Scheduled(cron = "${arguslog.retention.cron:`0 0 3 * * *`}", zoneId = "UTC")
  public void run() {
    lock.runExclusively(LOCK_NAME, service::runOnce);
  }
}

package org.arguslog.worker.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micronaut.context.ApplicationContext;
import io.micronaut.scheduling.annotation.Scheduled;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.arguslog.worker.retention.application.RetentionPurgeJob;
import org.arguslog.worker.support.PostgresSupport;
import org.arguslog.worker.support.WorkerContexts;
import org.arguslog.worker.tier.application.TierExpiryJob;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class ScheduledJobsLockTest {

  private static final String EVERY_SECOND = "* * * * * *";

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  @Test
  void bothScheduledJobsFireAndAskForTheirOwnLock() throws SQLException {
    PrintStream original = System.out;
    ByteArrayOutputStream console = new ByteArrayOutputStream();
    System.setOut(new PrintStream(console, true, StandardCharsets.UTF_8));
    try (Connection _ = otherReplica();
        ApplicationContext _ = context(crons(EVERY_SECOND, EVERY_SECOND))) {
      await()
          .atMost(Duration.ofSeconds(20))
          .untilAsserted(
              () ->
                  assertThat(console.toString(StandardCharsets.UTF_8))
                      .contains(
                          "job retention-purge is running on another replica; skipping",
                          "job tier-expiry is running on another replica; skipping"));
    } finally {
      System.setOut(original);
    }
  }

  @Test
  void cronsDefaultToSixFieldsInUtc() {
    try (ApplicationContext context = context(Map.of())) {
      assertSchedule(context, RetentionPurgeJob.class, "0 0 3 * * *");
      assertSchedule(context, TierExpiryJob.class, "0 0 4 * * *");
    }
  }

  @Test
  void cronsComeFromTheEnvironment() {
    try (ApplicationContext context = context(crons("0 15 1 * * *", "0 45 2 * * *"))) {
      assertSchedule(context, RetentionPurgeJob.class, "0 15 1 * * *");
      assertSchedule(context, TierExpiryJob.class, "0 45 2 * * *");
    }
  }

  private static void assertSchedule(ApplicationContext context, Class<?> job, String cron) {
    var run = context.getBeanDefinition(job).getRequiredMethod("run");
    assertThat(run.stringValue(Scheduled.class, "cron")).contains(cron);
    assertThat(run.stringValue(Scheduled.class, "zoneId")).contains("UTC");
  }

  private static Map<String, String> crons(String retention, String tier) {
    return Map.of("RETENTION_CRON", retention, "ARGUSLOG_TIER_EXPIRY_CRON", tier);
  }

  private static ApplicationContext context(Map<String, String> crons) {
    Map<String, String> settings = new HashMap<>(crons);
    settings.put("DATABASE_URL", POSTGRES.getJdbcUrl());
    settings.put("DATABASE_USER", POSTGRES.getUsername());
    settings.put("DATABASE_PASSWORD", POSTGRES.getPassword());
    settings.put("ARGUSLOG_WORKER_STREAM_ENABLED", "false");
    settings.put("ARGUSLOG_WORKER_ALERTS_STREAM_ENABLED", "false");
    return WorkerContexts.builder(settings).start();
  }

  /** Holds both job locks, so that neither job touches data. */
  private static Connection otherReplica() throws SQLException {
    Connection connection =
        DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    try (Statement statement = connection.createStatement()) {
      statement.execute(
          "SELECT pg_advisory_lock(hashtextextended('retention-purge', 0)),"
              + " pg_advisory_lock(hashtextextended('tier-expiry', 0))");
    }
    return connection;
  }
}

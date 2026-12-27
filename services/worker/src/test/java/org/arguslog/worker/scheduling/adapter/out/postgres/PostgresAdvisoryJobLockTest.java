package org.arguslog.worker.scheduling.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.arguslog.worker.scheduling.application.port.JobLock;
import org.arguslog.worker.support.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Two replicas, each with its own context and pool, competing for one lock. */
@Testcontainers
class PostgresAdvisoryJobLockTest {

  private static final String NAME = "job-under-test";
  private static final Duration BOUND = Duration.ofSeconds(20);

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext first;
  private static ApplicationContext second;

  @BeforeAll
  static void start() {
    first = PostgresSupport.context(POSTGRES);
    second = PostgresSupport.context(POSTGRES);
  }

  @AfterAll
  static void stop() {
    if (first != null) first.close();
    if (second != null) second.close();
  }

  @Test
  void onlyOneHolderRunsAtATime() throws Exception {
    Holder holder = Holder.start(lock(first));
    AtomicInteger runs = new AtomicInteger();

    lock(second).runExclusively(NAME, runs::incrementAndGet);
    assertThat(runs).hasValue(0);

    holder.finish();
    lock(second).runExclusively(NAME, runs::incrementAndGet);
    assertThat(runs).hasValue(1);
  }

  @Test
  void aFailingJobReleasesTheLock() {
    AtomicInteger runs = new AtomicInteger();

    assertThatThrownBy(
            () ->
                lock(first)
                    .runExclusively(
                        NAME,
                        () -> {
                          throw new IllegalStateException("job failed");
                        }))
        .hasMessage("job failed");

    lock(second).runExclusively(NAME, runs::incrementAndGet);
    assertThat(runs).hasValue(1);
  }

  @Test
  void aHolderThatLosesItsConnectionNoLongerHoldsTheLock() throws Exception {
    Holder holder = Holder.start(lock(first));
    terminateLockSessions();
    AtomicInteger runs = new AtomicInteger();

    lock(second).runExclusively(NAME, runs::incrementAndGet);
    assertThat(runs).hasValue(1);

    holder.finish();
    lock(first).runExclusively(NAME, runs::incrementAndGet);
    assertThat(runs).hasValue(2);
  }

  private static JobLock lock(ApplicationContext context) {
    return context.getBean(JobLock.class);
  }

  /** Waits for the sessions to be gone, so that their locks are free. */
  private static void terminateLockSessions() throws SQLException {
    try (Connection connection =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Statement statement = connection.createStatement()) {
      statement.execute(
          "SELECT pg_terminate_backend(pid, 10000) FROM pg_locks WHERE locktype = 'advisory'");
    }
  }

  /** A job that holds the lock until told to end. */
  private record Holder(CountDownLatch release, CompletableFuture<Void> job) {

    static Holder start(JobLock lock) throws InterruptedException {
      CountDownLatch running = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      CompletableFuture<Void> job =
          CompletableFuture.runAsync(
              () ->
                  lock.runExclusively(
                      NAME,
                      () -> {
                        running.countDown();
                        try {
                          release.await(BOUND.toSeconds(), TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                          throw new IllegalStateException(e);
                        }
                      }));
      assertThat(running.await(BOUND.toSeconds(), TimeUnit.SECONDS)).isTrue();
      return new Holder(release, job);
    }

    void finish() throws Exception {
      release.countDown();
      job.get(BOUND.toSeconds(), TimeUnit.SECONDS);
    }
  }
}

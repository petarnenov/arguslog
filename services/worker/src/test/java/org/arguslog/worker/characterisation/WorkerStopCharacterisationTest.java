package org.arguslog.worker.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.arguslog.worker.characterisation.support.Database;
import org.arguslog.worker.characterisation.support.Entries;
import org.arguslog.worker.characterisation.support.SeededProject;
import org.arguslog.worker.characterisation.support.Streams;
import org.arguslog.worker.characterisation.support.WorkerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkerStopCharacterisationTest {

  private static final Duration DEADLINE = Duration.ofSeconds(30);

  private WorkerService worker;
  private Database database;
  private Streams streams;
  private SeededProject project;

  @BeforeEach
  void start() {
    worker = WorkerService.prepare();
    database = worker.database();
    streams = worker.streams();
    project = SeededProject.create(database, "stopping");
  }

  @AfterEach
  void stop() {
    worker.close();
  }

  @Test
  void entryPublishedBeforeTheFirstStartIsConsumed() {
    publishEvent();

    worker.startWorker();

    awaitStoredEvents("1");
  }

  @Test
  void stoppedWorkerTakesNothingAndCatchesUpOnTheNextStart() {
    worker.startWorker();
    worker.stopWorker();

    publishEvent();

    assertThat(pendingIds()).isEmpty();
    assertThat(project.eventCount(database)).isEqualTo("0");
    worker.startWorker();
    awaitStoredEvents("1");
  }

  @Test
  void entryThatFailedIsNotReadAgainAfterARestart() {
    long lateProject = 424_242L;
    worker.startWorker();
    streams.publish(Streams.INCOMING, Entries.event(lateProject, UUID.randomUUID(), "{}"));
    publishEvent();
    awaitStoredEvents("1");
    worker.stopWorker();
    database.execute(
        "INSERT INTO projects (id, org_id, slug, name, platform)"
            + " VALUES (?, ?, 'late', 'late', 'javascript')",
        lateProject,
        project.orgId());

    worker.startWorker();
    publishEvent();

    awaitStoredEvents("2");
    assertThat(database.value("SELECT count(*) FROM events WHERE project_id = " + lateProject))
        .isEqualTo("0");
    assertThat(pendingIds()).isEmpty();
  }

  /** An entry being stored when the worker stops stays pending until another replica takes it. */
  @Test
  void entryInFlightAtStopIsProcessedByAnotherConsumer() throws Exception {
    worker.startWorker();
    try (Connection blocker =
            DriverManager.getConnection(database.url(), database.user(), database.password());
        Statement statement = blocker.createStatement()) {
      blocker.setAutoCommit(false);
      statement.execute("LOCK TABLE events IN EXCLUSIVE MODE");
      publishEvent();
      awaitBlockedInsert();

      CompletableFuture.runAsync(worker::stopWorker).get(DEADLINE.toSeconds(), TimeUnit.SECONDS);
      assertThat(pendingIds()).hasSize(1);
      blocker.rollback();
    }
    await().atMost(DEADLINE).untilAsserted(() -> assertThat(blockedInserts()).isEqualTo("0"));

    worker.startWorker(
        Map.of(
            "HOSTNAME", "characterisation-successor",
            "ARGUSLOG_WORKER_RECLAIM_MIN_IDLE", "1s",
            "ARGUSLOG_WORKER_RECLAIM_INTERVAL", "200ms"));

    await().atMost(DEADLINE).untilAsserted(() -> assertThat(pendingIds()).isEmpty());
    assertThat(project.eventCount(database)).isEqualTo("1");
    assertThat(
            database.value(
                "SELECT occurrence_count FROM issues WHERE project_id = " + project.projectId()))
        .isEqualTo("1");
  }

  private String publishEvent() {
    return streams.publish(
        Streams.INCOMING,
        Entries.event(project.projectId(), UUID.randomUUID(), "{\"message\":\"boom\"}"));
  }

  private void awaitStoredEvents(String count) {
    await()
        .atMost(DEADLINE)
        .untilAsserted(() -> assertThat(project.eventCount(database)).isEqualTo(count));
  }

  private void awaitBlockedInsert() {
    await().atMost(DEADLINE).untilAsserted(() -> assertThat(blockedInserts()).isEqualTo("1"));
  }

  private String blockedInserts() {
    return database.value(
        "SELECT count(*) FROM pg_stat_activity"
            + " WHERE wait_event_type = 'Lock' AND query LIKE '%INSERT INTO events%'");
  }

  private java.util.List<String> pendingIds() {
    return streams.pendingIds(Streams.INCOMING, Streams.INCOMING_GROUP);
  }
}

package org.arguslog.worker.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micronaut.context.ApplicationContext;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.arguslog.worker.characterisation.support.AlertSetup;
import org.arguslog.worker.characterisation.support.Entries;
import org.arguslog.worker.characterisation.support.SeededProject;
import org.arguslog.worker.characterisation.support.Streams;
import org.arguslog.worker.characterisation.support.WebhookSink;
import org.arguslog.worker.characterisation.support.WorkerService;
import org.arguslog.worker.event.application.port.EventStore;
import org.arguslog.worker.event.application.port.Fingerprinter;
import org.arguslog.worker.event.domain.IncomingEvent;
import org.arguslog.worker.support.WorkerContexts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a replica does with entries that another one received and never acknowledged. */
class RedeliveryIntegrationTest {

  private static final Duration BOUND = Duration.ofSeconds(30);
  private static final Map<String, String> FAST_RECLAIM =
      Map.of(
          "ARGUSLOG_WORKER_RECLAIM_MIN_IDLE", "200ms",
          "ARGUSLOG_WORKER_RECLAIM_INTERVAL", "200ms",
          "ARGUSLOG_WORKER_RECLAIM_PAGE_SIZE", "2");
  private static final String PAYLOAD =
      "{\"exception\":{\"values\":[{\"type\":\"TypeError\",\"value\":\"boom\"}]}}";

  private WorkerService worker;
  private WebhookSink sink;
  private SeededProject project;

  @BeforeEach
  void prepare() {
    worker = WorkerService.prepare();
    sink = WebhookSink.start();
    project = SeededProject.create(worker.database(), "redelivery");
    long destination =
        AlertSetup.webhookDestination(worker, project.orgId(), sink.url("/hook"), "secret");
    AlertSetup.ruleForEveryEvent(worker.database(), project.projectId(), destination);
  }

  @AfterEach
  void close() {
    worker.close();
    sink.close();
  }

  @Test
  void entriesOfADeadReplicaAreReclaimedOverSeveralPages() {
    for (int i = 0; i < 5; i++) {
      publishEvent();
    }
    worker.streams().leaveToDeadConsumer(Streams.INCOMING, Streams.INCOMING_GROUP);

    worker.startWorker(FAST_RECLAIM);

    await()
        .atMost(BOUND)
        .untilAsserted(
            () -> {
              assertThat(worker.streams().pendingIds(Streams.INCOMING, Streams.INCOMING_GROUP))
                  .isEmpty();
              assertThat(project.eventCount(worker.database())).isEqualTo("5");
            });
    assertThat(occurrences()).isEqualTo("5");
  }

  @Test
  void eventCommittedButNeverAnnouncedStillReachesAlertEvaluation() {
    Map<String, String> entry = publishEvent();
    worker.streams().leaveToDeadConsumer(Streams.INCOMING, Streams.INCOMING_GROUP);
    storeWithoutAnnouncing(entry);

    worker.startWorker(FAST_RECLAIM);

    await()
        .atMost(BOUND)
        .untilAsserted(
            () -> {
              assertThat(sink.at("/hook")).hasSize(1);
              assertThat(worker.streams().pendingIds(Streams.INCOMING, Streams.INCOMING_GROUP))
                  .isEmpty();
            });
    assertThat(worker.streams().entries(Streams.PERSISTED))
        .singleElement()
        .satisfies(
            announced ->
                assertThat(announced)
                    .containsEntry("newIssue", "true")
                    .containsEntry("occurrenceCount", "1"));
    assertThat(project.eventCount(worker.database())).isEqualTo("1");
    assertThat(occurrences()).isEqualTo("1");
  }

  @Test
  void alertEntryOfADeadReplicaIsReclaimed() {
    long issueId = project.issue(worker.database(), "boom");
    worker.streams().publish(Streams.PERSISTED, Entries.alert(project.projectId(), issueId));
    worker.streams().leaveToDeadConsumer(Streams.PERSISTED, Streams.PERSISTED_GROUP);

    worker.startWorker(FAST_RECLAIM);

    await()
        .atMost(BOUND)
        .untilAsserted(
            () -> {
              assertThat(sink.at("/hook")).hasSize(1);
              assertThat(worker.streams().pendingIds(Streams.PERSISTED, Streams.PERSISTED_GROUP))
                  .isEmpty();
            });
  }

  private Map<String, String> publishEvent() {
    Map<String, String> entry = Entries.event(project.projectId(), UUID.randomUUID(), PAYLOAD);
    worker.streams().publish(Streams.INCOMING, entry);
    return entry;
  }

  /** The database commit of a replica that died before it could publish the persisted event. */
  private void storeWithoutAnnouncing(Map<String, String> entry) {
    Map<String, String> settings = new HashMap<>(worker.settings());
    settings.put("ARGUSLOG_WORKER_STREAM_ENABLED", "false");
    settings.put("ARGUSLOG_WORKER_ALERTS_STREAM_ENABLED", "false");
    try (ApplicationContext context = WorkerContexts.builder(settings).start()) {
      IncomingEvent event =
          new IncomingEvent(
              UUID.fromString(entry.get("eventId")),
              project.projectId(),
              entry.get("dsnPublicKey"),
              Instant.parse(entry.get("receivedAt")),
              entry.get("rawPayload"),
              entry.get("clientIp"),
              entry.get("userAgent"));
      context
          .getBean(EventStore.class)
          .persist(event, context.getBean(Fingerprinter.class).compute(PAYLOAD), null);
    }
  }

  private String occurrences() {
    return worker
        .database()
        .value(
            "SELECT sum(occurrence_count) FROM issues WHERE project_id = " + project.projectId());
  }
}

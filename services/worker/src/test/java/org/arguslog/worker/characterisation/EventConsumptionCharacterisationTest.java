package org.arguslog.worker.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.arguslog.worker.characterisation.support.Database;
import org.arguslog.worker.characterisation.support.Entries;
import org.arguslog.worker.characterisation.support.SeededProject;
import org.arguslog.worker.characterisation.support.Streams;
import org.arguslog.worker.characterisation.support.WorkerService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class EventConsumptionCharacterisationTest {

  private static final Duration DEADLINE = Duration.ofSeconds(30);
  private static final String BOOM =
      "{\"exception\":{\"values\":[{\"type\":\"IllegalStateException\",\"value\":\"boom\","
          + "\"stacktrace\":{\"frames\":[{\"function\":\"run\",\"filename\":\"App.java\",\"lineno\":7}]}}]},"
          + "\"tags\":{\"env\":\"prod\"}}";
  private static final long MISSING_PROJECT = 999_999L;

  private static WorkerService worker;
  private static Database database;
  private static Streams streams;

  @BeforeAll
  static void start() {
    worker = WorkerService.start();
    database = worker.database();
    streams = worker.streams();
  }

  @AfterAll
  static void stop() {
    worker.close();
  }

  @Test
  void eventEntryIsPersistedAsAnIssueAndAnEventAndAcknowledged() {
    SeededProject project = SeededProject.create(database, "persisting");
    UUID eventId = UUID.randomUUID();

    String entry = publish(Entries.event(project.projectId(), eventId, BOOM));

    awaitAcknowledged(entry, project);
    assertThat(
            database.value(
                "SELECT concat_ws('|', fingerprint, status, level, title, culprit,"
                    + " occurrence_count) FROM issues WHERE project_id = "
                    + project.projectId()))
        .isEqualTo(
            "a88b935a75527d3223c55dd98cc666b2|unresolved|error|IllegalStateException: boom|run at App.java:7|1");
    assertThat(database.value("SELECT id FROM events WHERE project_id = " + project.projectId()))
        .isEqualTo(eventId.toString());
  }

  @Test
  void persistedEventIsAnnouncedOnTheAlertStreamWithExactlyTheseFields() {
    SeededProject project = SeededProject.create(database, "announcing");

    String entry = publish(Entries.event(project.projectId(), UUID.randomUUID(), BOOM));

    awaitAcknowledged(entry, project);
    Map<String, String> announced =
        streams.entries(Streams.PERSISTED).stream()
            .filter(fields -> fields.get("projectId").equals(Long.toString(project.projectId())))
            .findFirst()
            .orElseThrow();
    assertThat(announced)
        .containsOnlyKeys(
            "issueId",
            "projectId",
            "level",
            "newIssue",
            "occurrenceCount",
            "firstSeenAt",
            "lastSeenAt",
            "tags")
        .containsEntry("level", "error")
        .containsEntry("newIssue", "true")
        .containsEntry("occurrenceCount", "1")
        .containsEntry("tags", "{\"env\":\"prod\"}");
    assertThat(Instant.parse(announced.get("firstSeenAt")))
        .isEqualTo(Instant.parse(announced.get("lastSeenAt")));
  }

  @Test
  void jsonWithoutExceptionOrMessageIsKeptUnderTheUnknownIssueAndAcknowledged() {
    SeededProject project = SeededProject.create(database, "salvaging");

    String entry = publish(Entries.event(project.projectId(), UUID.randomUUID(), "{}"));

    awaitAcknowledged(entry, project);
    assertThat(
            database.value(
                "SELECT concat_ws('|', fingerprint, title) FROM issues WHERE project_id = "
                    + project.projectId()))
        .isEqualTo("unknown|Unparseable event");
  }

  @Test
  void entryWithAMissingFieldIsAcknowledgedAndDropped() {
    SeededProject project = SeededProject.create(database, "incomplete");

    String malformed = publish(Map.of("projectId", Long.toString(project.projectId())));

    assertDroppedBeforeTheNextEntry(malformed, project);
  }

  @Test
  void entryWithAnUnreadableEventIdIsAcknowledgedAndDropped() {
    SeededProject project = SeededProject.create(database, "unreadable");
    Map<String, String> fields =
        new java.util.HashMap<>(Entries.event(project.projectId(), UUID.randomUUID(), "{}"));
    fields.put("eventId", "not-a-uuid");

    String malformed = publish(fields);

    assertDroppedBeforeTheNextEntry(malformed, project);
  }

  /** A rejection that would repeat on every delivery is acknowledged, so nothing redelivers it. */
  @Test
  void entryThatCannotBeStoredIsNotLeftPending() {
    String failing = publish(Entries.event(MISSING_PROJECT, UUID.randomUUID(), BOOM));

    assertHandledAndNotPending(failing);
  }

  /** Ingest accepts such a body with 202; the worker can never store it. */
  @Test
  void payloadThatIsNotJsonIsLostWithoutRows() {
    SeededProject project = SeededProject.create(database, "not-json");

    String failing = publish(Entries.event(project.projectId(), UUID.randomUUID(), "{not json"));

    assertHandledAndNotPending(failing);
    assertThat(project.issueCount(database)).isEqualTo("0");
    assertThat(project.eventCount(database)).isEqualTo("0");
  }

  @Test
  void consumerIsNamedAfterTheHostname() {
    SeededProject project = SeededProject.create(database, "naming");

    awaitAcknowledged(
        publish(Entries.event(project.projectId(), UUID.randomUUID(), BOOM)), project);

    assertThat(streams.consumers(Streams.INCOMING, Streams.INCOMING_GROUP))
        .contains(WorkerService.CONSUMER_NAME);
  }

  private static String publish(Map<String, String> fields) {
    return streams.publish(Streams.INCOMING, fields);
  }

  /** Entries are handled in order, so a stored follower proves the earlier one was handled. */
  private static void awaitHandledUpTo(SeededProject follower) {
    await()
        .atMost(DEADLINE)
        .untilAsserted(() -> assertThat(follower.eventCount(database)).isNotEqualTo("0"));
  }

  private static void awaitAcknowledged(String entry, SeededProject project) {
    awaitHandledUpTo(project);
    await().atMost(DEADLINE).untilAsserted(() -> assertThat(pendingIds()).doesNotContain(entry));
  }

  private static void assertDroppedBeforeTheNextEntry(String malformed, SeededProject project) {
    String next = publish(Entries.event(project.projectId(), UUID.randomUUID(), BOOM));

    awaitAcknowledged(next, project);
    assertThat(pendingIds()).doesNotContain(malformed);
    assertThat(project.eventCount(database)).isEqualTo("1");
  }

  private static void assertHandledAndNotPending(String entry) {
    SeededProject follower =
        SeededProject.create(database, "follower-" + UUID.randomUUID().toString().substring(0, 8));

    awaitAcknowledged(
        publish(Entries.event(follower.projectId(), UUID.randomUUID(), BOOM)), follower);

    assertThat(pendingIds()).doesNotContain(entry);
  }

  private static java.util.List<String> pendingIds() {
    return streams.pendingIds(Streams.INCOMING, Streams.INCOMING_GROUP);
  }
}

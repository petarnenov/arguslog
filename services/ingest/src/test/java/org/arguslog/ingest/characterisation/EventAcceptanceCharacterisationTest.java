package org.arguslog.ingest.characterisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.arguslog.ingest.characterisation.support.Http;
import org.arguslog.ingest.characterisation.support.IngestService;
import org.arguslog.ingest.characterisation.support.Reply;
import org.arguslog.ingest.characterisation.support.SeededProject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class EventAcceptanceCharacterisationTest {

  private static IngestService ingest;
  private static SeededProject project;

  @BeforeAll
  static void start() {
    ingest = IngestService.start();
    project = SeededProject.create(ingest.database(), "accepting");
  }

  @AfterAll
  static void stop() {
    ingest.close();
  }

  @Test
  void acceptedEventIsAnswered202WithItsIdAndCounted() {
    Reply reply = send("{\"message\":\"boom\"}");

    assertThat(reply.status()).isEqualTo(202);
    assertThat(reply.contentType()).isEqualTo("application/json");
    assertThat(reply.object()).containsOnlyKeys("eventId");
    assertThat(UUID.fromString((String) reply.object().get("eventId"))).isNotNull();
    assertThat(
            ingest
                .database()
                .value("SELECT events_count FROM quotas WHERE org_id = " + project.orgId()))
        .isNotEqualTo("0");
  }

  @Test
  void streamEntryCarriesExactlyTheseFields() {
    String payload = "{\"message\":\"a  b\",\"n\":1.50}";
    Instant before = Instant.now();

    Reply reply =
        caller()
            .header("X-Forwarded-For", "203.0.113.7, 10.0.0.1")
            .header("User-Agent", "characterisation/1.0")
            .post(project.eventsPath(), payload);

    Map<String, String> fields = lastEntry();
    assertThat(fields)
        .containsOnlyKeys(
            "eventId",
            "projectId",
            "dsnPublicKey",
            "receivedAt",
            "rawPayload",
            "clientIp",
            "userAgent")
        .containsEntry("eventId", (String) reply.object().get("eventId"))
        .containsEntry("projectId", Long.toString(project.projectId()))
        .containsEntry("dsnPublicKey", project.publicKey())
        .containsEntry("rawPayload", payload)
        .containsEntry("clientIp", "203.0.113.7")
        .containsEntry("userAgent", "characterisation/1.0");
    assertThat(Instant.parse(fields.get("receivedAt"))).isBetween(before, Instant.now());
  }

  @Test
  void peerAddressIsRecordedWithoutAForwardedHeader() {
    send("{}");

    assertThat(lastEntry().get("clientIp")).isIn("127.0.0.1", "0:0:0:0:0:0:0:1");
  }

  @Test
  void malformedJsonIsAcceptedAsItIs() {
    Reply reply = send("{not json");

    assertThat(reply.status()).isEqualTo(202);
    assertThat(lastEntry()).containsEntry("rawPayload", "{not json");
  }

  private static Http caller() {
    return ingest.http().header("X-Arguslog-Auth", "Arguslog DSN " + project.publicKey());
  }

  private static Reply send(String payload) {
    return caller().post(project.eventsPath(), payload);
  }

  private static Map<String, String> lastEntry() {
    return ingest.publishedEvents().getLast().getBody();
  }
}

package org.arguslog.ingest.characterisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.arguslog.ingest.characterisation.support.Http;
import org.arguslog.ingest.characterisation.support.IngestService;
import org.arguslog.ingest.characterisation.support.Reply;
import org.arguslog.ingest.characterisation.support.SeededProject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class EventRefusalCharacterisationTest {

  private static final int BURST = 60;

  private static IngestService ingest;
  private static SeededProject project;

  @BeforeAll
  static void start() {
    ingest = IngestService.start();
    project = SeededProject.create(ingest.database(), "refusing");
  }

  @AfterAll
  static void stop() {
    ingest.close();
  }

  @TestFactory
  Stream<DynamicTest> missingOrMalformedDsnHeaderIsRefused() {
    return Stream.of("", "Bearer abc", "Arguslog DSN ", "arguslog dsn key")
        .map(
            header ->
                DynamicTest.dynamicTest(
                    "header '" + header + "'",
                    () -> {
                      Http caller = ingest.http().header("X-Arguslog-Auth", header);

                      assertRefused(
                          caller.post(project.eventsPath(), "{}"), 401, "missing_or_malformed_dsn");
                    }));
  }

  @Test
  void absentDsnHeaderIsRefused() {
    Reply reply = ingest.http().post(project.eventsPath(), "{}");

    assertRefused(reply, 401, "missing_or_malformed_dsn");
  }

  @Test
  void unknownKeyIsRefused() {
    assertRefused(send(project.eventsPath(), "nobody", "{}"), 401, "invalid_dsn");
  }

  @Test
  void keyOfAnotherProjectIsRefused() {
    SeededProject other = SeededProject.create(ingest.database(), "bystander");

    assertRefused(send(project.eventsPath(), other.publicKey(), "{}"), 401, "invalid_dsn");
  }

  @TestFactory
  Stream<DynamicTest> disabledOrSecretKeyIsRefused() {
    return Stream.of(
            new String[] {"disabled", "active = false"},
            new String[] {"secret", "dsn_secret_hash = 'stored-hash'"})
        .map(
            keyCase ->
                DynamicTest.dynamicTest(
                    keyCase[0],
                    () -> {
                      SeededProject changed = SeededProject.create(ingest.database(), keyCase[0]);
                      ingest
                          .database()
                          .execute(
                              "UPDATE project_keys SET "
                                  + keyCase[1]
                                  + " WHERE project_id = "
                                  + changed.projectId());

                      assertRefused(
                          send(changed.eventsPath(), changed.publicKey(), "{}"),
                          401,
                          "invalid_dsn");
                    }));
  }

  @Test
  void exhaustedMonthlyQuotaIsRefusedWithoutRetryAfter() {
    SeededProject full = SeededProject.create(ingest.database(), "full");
    ingest
        .database()
        .execute(
            "INSERT INTO quotas (org_id, period_start, events_count)"
                + " VALUES (?, date_trunc('month', now() AT TIME ZONE 'UTC')::date, 5000)",
            full.orgId());

    Reply reply = send(full.eventsPath(), full.publicKey(), "{}");

    assertRefused(reply, 429, "quota_exceeded");
    assertThat(reply.header("retry-after")).isNull();
  }

  @Test
  void burstAboveTheLimitIsRefusedWithRetryAfter() {
    SeededProject bursting = SeededProject.create(ingest.database(), "bursting");
    int accepted = 0;
    Reply reply = send(bursting.eventsPath(), bursting.publicKey(), "{}");
    while (reply.status() == 202 && accepted < 10 * BURST) {
      accepted++;
      reply = send(bursting.eventsPath(), bursting.publicKey(), "{}");
    }

    assertThat(accepted).isBetween(BURST, 2 * BURST);
    assertThat(reply.status()).isEqualTo(429);
    assertThat(reply.object()).isEqualTo(Map.of("error", "rate_limited"));
    assertThat(reply.header("retry-after")).isEqualTo("1");
  }

  @Test
  void oversizeBodyIsRefusedBeforeTheKeyIsChecked() {
    String oversize = "x".repeat(204_801);

    assertRefused(send(project.eventsPath(), "nobody", oversize), 413, "payload_too_large");
  }

  @Test
  void bodyAtTheSizeLimitIsAccepted() {
    Reply reply = send(project.eventsPath(), project.publicKey(), "x".repeat(204_800));

    assertThat(reply.status()).isEqualTo(202);
  }

  @Test
  void emptyBodyGetsTheDefaultErrorBody() {
    assertDefaultError(
        send(project.eventsPath(), project.publicKey(), ""),
        400,
        "Bad Request",
        project.eventsPath());
  }

  @Test
  void wrongContentTypeIsUnsupported() {
    Reply reply =
        ingest.http().header("Content-Type", "text/plain").send("POST", project.eventsPath(), "{}");

    assertDefaultError(reply, 415, "Unsupported Media Type", project.eventsPath());
  }

  @Test
  void readingTheEventEndpointIsNotAllowed() {
    Reply reply = ingest.http().get(project.eventsPath());

    assertDefaultError(reply, 405, "Method Not Allowed", project.eventsPath());
    assertThat(reply.header("allow")).isEqualTo("POST");
  }

  @Test
  void nonNumericProjectIdIsABadRequest() {
    Reply reply = send("/api/abc/events", project.publicKey(), "{}");

    assertDefaultError(reply, 400, "Bad Request", "/api/abc/events");
  }

  @Test
  void unknownPathGetsTheDefaultErrorBody() {
    assertDefaultError(ingest.http().get("/nope"), 404, "Not Found", "/nope");
  }

  private static Reply send(String path, String key, String payload) {
    return ingest.http().header("X-Arguslog-Auth", "Arguslog DSN " + key).post(path, payload);
  }

  private static void assertRefused(Reply reply, int status, String error) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(status);
    assertThat(reply.contentType()).isEqualTo("application/json");
    assertThat(reply.object()).isEqualTo(Map.of("error", error));
  }

  private static void assertDefaultError(Reply reply, int status, String error, String path) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(status);
    assertThat(reply.contentType()).isEqualTo("application/json");
    Map<String, Object> body = new LinkedHashMap<>(reply.object());
    assertThat(body.remove("timestamp")).isNotNull();
    assertThat(body)
        .isEqualTo(Map.of("status", BigDecimal.valueOf(status), "error", error, "path", path));
  }
}

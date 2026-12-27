package org.arguslog.ingest.characterisation;

import static org.assertj.core.api.Assertions.assertThat;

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

class TransportBoundaryCharacterisationTest {

  private static final String ORIGIN = "http://any.customer.test";

  private static IngestService ingest;
  private static SeededProject project;

  @BeforeAll
  static void start() {
    ingest = IngestService.start();
    project = SeededProject.create(ingest.database(), "boundary");
  }

  @AfterAll
  static void stop() {
    ingest.close();
  }

  @TestFactory
  Stream<DynamicTest> oversizeBodiesReceiveTheSameAnswer() {
    return Stream.of(204_801, 11 * 1024 * 1024)
        .map(
            size ->
                DynamicTest.dynamicTest(
                    size + " bytes",
                    () -> {
                      Reply reply =
                          ingest
                              .http()
                              .header("Origin", ORIGIN)
                              .header("X-Arguslog-Auth", "Arguslog DSN " + project.publicKey())
                              .post(project.eventsPath(), "x".repeat(size));

                      assertThat(reply.status()).as(reply.body()).isEqualTo(413);
                      assertThat(reply.contentType()).isEqualTo("application/json");
                      assertThat(reply.object()).isEqualTo(Map.of("error", "payload_too_large"));
                      assertThat(reply.header("access-control-allow-origin")).isIn(ORIGIN, "*");
                    }));
  }

  @TestFactory
  Stream<DynamicTest> preflightForAMethodThatIsNotAllowedIsRefused() {
    return Stream.of(
            new String[] {"/api/1/events", "DELETE"},
            new String[] {"/api/1/events", "GET"},
            new String[] {"/actuator/health", "POST"},
            new String[] {"/actuator/metrics", "DELETE"})
        .map(
            refused ->
                DynamicTest.dynamicTest(
                    refused[1] + " " + refused[0],
                    () -> {
                      Reply reply =
                          preflight(refused[0], refused[1]).send("OPTIONS", refused[0], null);

                      assertThat(reply.status()).isEqualTo(403);
                      assertThat(reply.header("access-control-allow-origin")).isNull();
                    }));
  }

  @TestFactory
  Stream<DynamicTest> managementPathsPassASimplePreflight() {
    return Stream.of("/actuator/info", "/actuator/metrics")
        .map(
            path ->
                DynamicTest.dynamicTest(
                    path,
                    () -> {
                      Reply reply = preflight(path, "GET").send("OPTIONS", path, null);

                      assertThat(reply.status()).isEqualTo(200);
                      assertThat(reply.header("access-control-allow-origin")).isEqualTo("*");
                    }));
  }

  @TestFactory
  Stream<DynamicTest> managementPathsAreReadable() {
    return Stream.of("/actuator/info", "/actuator/metrics", "/actuator/health")
        .map(
            path ->
                DynamicTest.dynamicTest(
                    path,
                    () -> {
                      Reply reply = ingest.http().header("Origin", ORIGIN).get(path);

                      assertThat(reply.status()).isEqualTo(200);
                      assertThat(reply.contentType())
                          .isEqualTo("application/vnd.spring-boot.actuator.v3+json");
                      assertThat(reply.header("access-control-allow-origin")).isEqualTo("*");
                    }));
  }

  @Test
  void eventPreflightWithOnlyUnknownHeadersIsRefused() {
    Reply reply =
        preflight("/api/1/events", "POST")
            .header("Access-Control-Request-Headers", "x-unknown")
            .send("OPTIONS", "/api/1/events", null);

    assertThat(reply.status()).isEqualTo(403);
    assertThat(reply.header("access-control-allow-origin")).isNull();
  }

  @Test
  void eventPreflightListsOnlyTheAllowedHeadersAndItsMaxAge() {
    Reply reply =
        preflight("/api/1/events", "POST")
            .header("Access-Control-Request-Headers", "x-arguslog-auth, x-unknown")
            .send("OPTIONS", "/api/1/events", null);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.header("access-control-allow-headers")).isEqualTo("x-arguslog-auth");
    assertThat(reply.header("access-control-max-age")).isEqualTo("3600");
  }

  @Test
  void headOfAnUnknownPathIsNotFoundWithoutABody() {
    Reply reply = ingest.http().send("HEAD", "/nope", null);

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.body()).isEmpty();
  }

  @Test
  void nonAsciiPayloadReachesTheStreamUnchanged() {
    String payload = "{\"message\":\"σφάλμα é 漢\"}";

    Reply reply =
        ingest
            .http()
            .header("X-Arguslog-Auth", "Arguslog DSN " + project.publicKey())
            .header("X-Forwarded-For", " ")
            .post(project.eventsPath(), payload);

    assertThat(reply.status()).isEqualTo(202);
    Map<String, String> fields = ingest.publishedEvents().getLast().getBody();
    assertThat(fields).containsEntry("rawPayload", payload);
    assertThat(fields.get("clientIp")).isIn("127.0.0.1", "0:0:0:0:0:0:0:1");
  }

  private static Http preflight(String path, String method) {
    return ingest.http().header("Origin", ORIGIN).header("Access-Control-Request-Method", method);
  }
}

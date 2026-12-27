package org.arguslog.ingest.characterisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.arguslog.ingest.characterisation.support.Http;
import org.arguslog.ingest.characterisation.support.IngestService;
import org.arguslog.ingest.characterisation.support.Reply;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class HealthAndCorsCharacterisationTest {

  private static final String ORIGIN = "http://any.customer.test";

  private static IngestService ingest;

  @BeforeAll
  static void start() {
    ingest = IngestService.start();
  }

  @AfterAll
  static void stop() {
    ingest.close();
  }

  @Test
  void healthReportsUpWithItsProbeGroups() {
    Reply reply = ingest.http().get("/actuator/health");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.contentType()).isEqualTo("application/vnd.spring-boot.actuator.v3+json");
    assertThat(reply.object())
        .isEqualTo(Map.of("status", "UP", "groups", List.of("liveness", "readiness")));
  }

  @TestFactory
  Stream<DynamicTest> probesReportUp() {
    return Stream.of("/actuator/health/liveness", "/actuator/health/readiness")
        .map(
            path ->
                DynamicTest.dynamicTest(
                    path,
                    () -> {
                      Reply reply = ingest.http().get(path);

                      assertThat(reply.status()).isEqualTo(200);
                      assertThat(reply.object()).isEqualTo(Map.of("status", "UP"));
                    }));
  }

  @Test
  void anyOriginPassesTheEventPreflightWithoutCredentials() {
    Reply reply =
        preflight("/api/1/events", "POST")
            .header("Access-Control-Request-Headers", "content-type, x-arguslog-auth")
            .send("OPTIONS", "/api/1/events", null);

    assertAllowed(reply, "POST");
  }

  @TestFactory
  Stream<DynamicTest> anyOriginPassesASimpleHealthPreflight() {
    return Stream.of("/actuator/health", "/actuator/health/liveness")
        .map(
            path ->
                DynamicTest.dynamicTest(
                    path,
                    () -> {
                      assertAllowed(preflight(path, "GET").send("OPTIONS", path, null), "GET");
                    }));
  }

  @TestFactory
  Stream<DynamicTest> healthPreflightAskingForARequestHeaderIsRefused() {
    return Stream.of("/actuator/health", "/actuator/health/liveness")
        .map(
            path ->
                DynamicTest.dynamicTest(
                    path,
                    () -> {
                      Reply reply =
                          preflight(path, "GET")
                              .header("Access-Control-Request-Headers", "content-type")
                              .send("OPTIONS", path, null);

                      assertThat(reply.status()).isEqualTo(403);
                      assertThat(reply.header("access-control-allow-origin")).isNull();
                    }));
  }

  @Test
  void refusedEventStillCarriesTheCorsHeader() {
    Reply reply = ingest.http().header("Origin", ORIGIN).post("/api/1/events", "{}");

    assertThat(reply.status()).isEqualTo(401);
    assertThat(reply.header("access-control-allow-origin")).isIn(ORIGIN, "*");
  }

  private static Http preflight(String path, String method) {
    return ingest.http().header("Origin", ORIGIN).header("Access-Control-Request-Method", method);
  }

  private static void assertAllowed(Reply reply, String method) {
    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.body()).isEmpty();
    assertThat(reply.header("access-control-allow-origin")).isIn(ORIGIN, "*");
    assertThat(reply.header("access-control-allow-credentials")).isNull();
    assertThat(reply.header("access-control-allow-methods")).contains(method);
  }
}

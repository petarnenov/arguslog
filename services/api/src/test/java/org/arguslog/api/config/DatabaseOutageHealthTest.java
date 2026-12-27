package org.arguslog.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class DatabaseOutageHealthTest {

  private static ApiWebServer api;

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(Map.of("DATABASE_URL", "jdbc:postgresql://127.0.0.1:1/arguslog"));
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @Test
  void aggregateHealthReportsDown() {
    Reply reply = api.anonymous().get("/actuator/health");

    assertThat(reply.status()).as(reply.body()).isEqualTo(503);
    assertThat(reply.contentType()).isEqualTo("application/vnd.spring-boot.actuator.v3+json");
    assertThat(reply.object())
        .isEqualTo(Map.of("status", "DOWN", "groups", List.of("liveness", "readiness")));
  }

  @Test
  void readinessStaysUp() {
    Reply reply = api.anonymous().get("/actuator/health/readiness");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object()).isEqualTo(Map.of("status", "UP"));
  }
}

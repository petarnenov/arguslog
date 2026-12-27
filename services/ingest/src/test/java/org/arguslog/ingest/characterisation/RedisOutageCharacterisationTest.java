package org.arguslog.ingest.characterisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.arguslog.ingest.characterisation.support.ClosedPort;
import org.arguslog.ingest.characterisation.support.IngestService;
import org.arguslog.ingest.characterisation.support.Reply;
import org.arguslog.ingest.characterisation.support.SeededProject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class RedisOutageCharacterisationTest {

  private static IngestService ingest;
  private static SeededProject project;

  @BeforeAll
  static void start() {
    ingest = IngestService.start(Map.of("REDIS_URL", "redis://127.0.0.1:" + ClosedPort.find()));
    project = SeededProject.create(ingest.database(), "redisless");
  }

  @AfterAll
  static void stop() {
    ingest.close();
  }

  @Test
  void aggregateHealthReportsDown() {
    Reply reply = ingest.http().get("/actuator/health");

    assertThat(reply.status()).as(reply.body()).isEqualTo(503);
    assertThat(reply.object())
        .isEqualTo(Map.of("status", "DOWN", "groups", List.of("liveness", "readiness")));
  }

  @Test
  void livenessStaysUp() {
    assertUp("/actuator/health/liveness");
  }

  @Test
  void readinessStaysUp() {
    assertUp("/actuator/health/readiness");
  }

  @Test
  void acceptedEventIsAnsweredWithTheFixedServerErrorBody() {
    Reply reply =
        ingest
            .http()
            .header("X-Arguslog-Auth", "Arguslog DSN " + project.publicKey())
            .post(project.eventsPath(), "{}");

    FixedServerError.assertAnswered(reply, project.eventsPath());
  }

  private static void assertUp(String path) {
    Reply reply = ingest.http().get(path);

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object()).isEqualTo(Map.of("status", "UP"));
  }
}

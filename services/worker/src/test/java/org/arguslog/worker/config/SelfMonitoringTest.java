package org.arguslog.worker.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micronaut.context.ApplicationContext;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.arguslog.sdk.Arguslog;
import org.arguslog.worker.characterisation.support.WebhookSink;
import org.arguslog.worker.support.WorkerContexts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class SelfMonitoringTest {

  @BeforeEach
  @AfterEach
  void resetSdk() {
    Arguslog.close();
  }

  @Test
  void anErrorLogReachesTheIngestOfTheDsn() {
    try (WebhookSink ingest = WebhookSink.start()) {
      String authority = URI.create(ingest.url("/")).getAuthority();
      try (ApplicationContext _ = context("arguslog://test-public-key@" + authority + "/api/7")) {
        LoggerFactory.getLogger(SelfMonitoringTest.class).error("self-monitoring probe");

        await()
            .atMost(Duration.ofSeconds(20))
            .untilAsserted(
                () ->
                    assertThat(ingest.at("/api/7/events"))
                        .anySatisfy(
                            delivery ->
                                assertThat(delivery.body()).contains("self-monitoring probe")));
      }
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  @Test
  void aBlankDsnLeavesTheSdkUntouched() {
    try (ApplicationContext _ = context("")) {
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  private static ApplicationContext context(String dsn) {
    return WorkerContexts.builder(
            Map.of(
                "ARGUSLOG_DSN", dsn,
                "DATABASE_URL", "jdbc:postgresql://127.0.0.1:1/arguslog",
                "REDIS_URL", "redis://127.0.0.1:1",
                "ARGUSLOG_WORKER_STREAM_ENABLED", "false",
                "ARGUSLOG_WORKER_ALERTS_STREAM_ENABLED", "false"))
        .start();
  }
}

package org.arguslog.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.arguslog.api.characterisation.support.LocalHttpSink;
import org.arguslog.api.testsupport.ApiWebServer;
import org.arguslog.sdk.Arguslog;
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
    try (LocalHttpSink ingest = new LocalHttpSink()) {
      try (ApiWebServer _ = ApiWebServer.start(Map.of("ARGUSLOG_DSN", dsnOf(ingest)))) {
        LoggerFactory.getLogger(SelfMonitoringTest.class).error("self-monitoring probe");

        String delivered = ingest.awaitBody(Duration.ofSeconds(20));

        assertThat(delivered).contains("self-monitoring probe");
      }
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  @Test
  void aBlankDsnLeavesTheSdkUntouched() {
    try (ApiWebServer _ = ApiWebServer.start(Map.of("ARGUSLOG_DSN", ""))) {
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  @Test
  void disabledSelfMonitoringLeavesTheSdkUntouchedDespiteADsn() {
    try (LocalHttpSink ingest = new LocalHttpSink();
        ApiWebServer _ =
            ApiWebServer.start(
                Map.of("ARGUSLOG_DSN", dsnOf(ingest), "ARGUSLOG_ENABLED", "false"))) {
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  private static String dsnOf(LocalHttpSink ingest) {
    return "arguslog://test-public-key@" + URI.create(ingest.url()).getAuthority() + "/api/7";
  }
}

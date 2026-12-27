package org.arguslog.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.core.joran.spi.JoranException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.arguslog.api.ApiApplication;
import org.arguslog.api.application.PlatformUseCase;
import org.arguslog.api.characterisation.support.LocalHttpSink;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.testsupport.ApiWebServer;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.ArguslogOptions;
import org.arguslog.sdk.logback.ArguslogLogbackAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class SelfMonitoringTest {

  private static final Duration DEADLINE = Duration.ofSeconds(20);
  private static final String MARKER_PASSWORD = "fake-marker-password";

  @BeforeEach
  @AfterEach
  void resetSdk() {
    Arguslog.close();
  }

  @Test
  void anErrorLogReachesTheIngestOfTheDsn() {
    try (LocalHttpSink ingest = new LocalHttpSink()) {
      Map<String, String> environment =
          Map.of(
              "ARGUSLOG_DSN", dsnOf(ingest),
              "ARGUSLOG_ENVIRONMENT", "self-test",
              "ARGUSLOG_RELEASE", "1.2.3");
      try (ApiWebServer _ = ApiWebServer.start(environment)) {
        LoggerFactory.getLogger(SelfMonitoringTest.class).error("self-monitoring probe");

        String delivered = ingest.awaitBody(DEADLINE);

        assertThat(delivered).contains("self-monitoring probe", "self-test", "1.2.3");
      }
      assertThat(Arguslog.getClient()).isNotNull();
    }
  }

  @Test
  void anUnhandledRouteErrorIsDeliveredOnce() {
    try (LocalHttpSink ingest = new LocalHttpSink();
        ApiWebServer api = failingPlatformRoute(dsnOf(ingest))) {
      callPlatforms(api);

      assertThat(deliveredSoFar(ingest))
          .singleElement()
          .satisfies(event -> assertThat(event).contains("route-failure"));
    }
  }

  @Test
  void theResponseToAnUnhandledErrorIsTheSameWithTheSdkOn() {
    Reply withoutSdk = platformsReply("");
    assertThat(Arguslog.getClient()).isNull();

    try (LocalHttpSink ingest = new LocalHttpSink()) {
      Reply withSdk = platformsReply(dsnOf(ingest));

      assertThat(Arguslog.getClient()).isNotNull();
      assertThat(withSdk.status()).isEqualTo(withoutSdk.status()).isEqualTo(500);
      assertThat(withSdk.contentType()).isEqualTo(withoutSdk.contentType());
      assertThat(withoutTimestamp(withSdk)).isEqualTo(withoutTimestamp(withoutSdk));
      assertThat(withSdk.body()).doesNotContain("route-failure");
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

  @Test
  void anInvalidDsnLogsOneWarningWithoutItsValueAndTheApiStarts() {
    PrintStream console = System.out;
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
    try (ApiWebServer api = ApiWebServer.start(Map.of("ARGUSLOG_DSN", "fake-marker-dsn"))) {
      assertThat(api.anonymous().get("/actuator/health/liveness").status()).isEqualTo(200);
      assertThat(Arguslog.getClient()).isNull();
    } finally {
      System.setOut(console);
    }

    assertThat(output.toString(StandardCharsets.UTF_8))
        .containsOnlyOnce("Arguslog did not start")
        .doesNotContain("fake-marker-dsn");
  }

  @Test
  void onlyErrorsAreReportedByDefault() throws JoranException {
    assertThat(reportedLevelWith(null)).isEqualTo("ERROR");
  }

  @Test
  void theLogLevelVariableSetsWhatIsReported() throws JoranException {
    assertThat(reportedLevelWith("WARN")).isEqualTo("WARN");
  }

  @Test
  void aFailedStartIsReportedOnceWithoutTheDatabasePassword(@TempDir Path directory)
      throws IOException, InterruptedException {
    try (LocalHttpSink ingest = new LocalHttpSink()) {
      Path output = directory.resolve("api.log");

      int exitCode =
          runApi(
              output,
              Map.of(
                  "PORT",
                  "0",
                  "ARGUSLOG_DSN",
                  dsnOf(ingest),
                  "DATABASE_URL",
                  "postgresql://arguslog:" + MARKER_PASSWORD + "@localhost:5432/arguslog"));

      assertThat(exitCode).as(Files.readString(output)).isEqualTo(1);
      assertThat(deliveredSoFar(ingest))
          .singleElement()
          .satisfies(
              event ->
                  assertThat(event)
                      .contains("framework-log", "[Filtered]")
                      .doesNotContain(MARKER_PASSWORD));
    }
  }

  private static ApiWebServer failingPlatformRoute(String dsn) {
    ApiWebServer api = ApiWebServer.start(Map.of("ARGUSLOG_DSN", dsn), PlatformUseCase.class);
    when(api.mock(PlatformUseCase.class).list())
        .thenThrow(new IllegalStateException("route-failure"));
    return api;
  }

  /** An anonymous caller is told only "unauthorized", so the server error needs a signed-in one. */
  private static Reply callPlatforms(ApiWebServer api) {
    return api.as(ApiWebServer.person("member")).get("/api/v1/platforms");
  }

  private static Reply platformsReply(String dsn) {
    try (ApiWebServer api = failingPlatformRoute(dsn)) {
      return callPlatforms(api);
    }
  }

  private static Map<String, Object> withoutTimestamp(Reply reply) {
    Map<String, Object> body = new LinkedHashMap<>(reply.object());
    assertThat(body.remove("timestamp")).isNotNull();
    return body;
  }

  /** The client delivers in order, so what was queued before the marker arrives before it. */
  private static List<String> deliveredSoFar(LocalHttpSink ingest) {
    // A forked process delivers on its own; only this process's client can send the marker.
    if (Arguslog.getClient() == null) {
      Arguslog.init(ArguslogOptions.builder().dsn(dsnOf(ingest)).build());
    }
    Arguslog.captureException(new IllegalStateException("settled-marker"));
    List<String> delivered = new ArrayList<>();
    for (String body = ingest.awaitBody(DEADLINE);
        !body.contains("settled-marker");
        body = ingest.awaitBody(DEADLINE)) {
      delivered.add(body);
    }
    return delivered;
  }

  /** Loads the shipped logback.xml; a system property stands in for the environment variable. */
  private String reportedLevelWith(String level) throws JoranException {
    LoggerContext logging = new LoggerContext();
    try {
      if (level != null) {
        System.setProperty("ARGUSLOG_LOG_LEVEL", level);
      }
      JoranConfigurator configurator = new JoranConfigurator();
      configurator.setContext(logging);
      configurator.doConfigure(getClass().getResource("/logback.xml"));
      return ((ArguslogLogbackAppender) logging.getLogger("ROOT").getAppender("ARGUSLOG"))
          .getMinLevel();
    } finally {
      logging.stop();
      System.clearProperty("ARGUSLOG_LOG_LEVEL");
    }
  }

  /** The real main class in its own process, where a failed start is logged and ends it. */
  private static int runApi(Path output, Map<String, String> environment)
      throws IOException, InterruptedException {
    ProcessBuilder builder =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                ApiApplication.class.getName())
            .redirectErrorStream(true)
            .redirectOutput(output.toFile());
    builder.environment().clear();
    builder.environment().putAll(environment);
    Process process = builder.start();
    try {
      assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("the api exited").isTrue();
      return process.exitValue();
    } finally {
      process.destroyForcibly();
    }
  }

  private static String dsnOf(LocalHttpSink ingest) {
    return "arguslog://test-public-key@" + URI.create(ingest.url()).getAuthority() + "/api/7";
  }
}

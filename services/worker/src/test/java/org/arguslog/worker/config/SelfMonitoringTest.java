package org.arguslog.worker.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micronaut.context.ApplicationContext;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.arguslog.sdk.Arguslog;
import org.arguslog.worker.WorkerApplication;
import org.arguslog.worker.characterisation.support.WebhookSink;
import org.arguslog.worker.support.WorkerContexts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class SelfMonitoringTest {

  private static final String MARKER_PASSWORD = "fake-marker-password";

  @BeforeEach
  @AfterEach
  void resetSdk() {
    Arguslog.close();
  }

  @Test
  void anErrorLogReachesTheIngestOfTheDsn() {
    try (WebhookSink ingest = WebhookSink.start()) {
      Map<String, String> settings =
          Map.of("ARGUSLOG_ENVIRONMENT", "self-test", "ARGUSLOG_RELEASE", "1.2.3");
      try (ApplicationContext _ = context(dsnOf(ingest), settings)) {
        LoggerFactory.getLogger(SelfMonitoringTest.class).error("self-monitoring probe");

        await()
            .atMost(Duration.ofSeconds(20))
            .untilAsserted(
                () ->
                    assertThat(ingest.at("/api/7/events"))
                        .anySatisfy(
                            delivery ->
                                assertThat(delivery.body())
                                    .contains("self-monitoring probe", "self-test", "1.2.3")));
      }
      assertThat(Arguslog.getClient()).isNotNull();
    }
  }

  @Test
  void aBlankDsnLeavesTheSdkUntouched() {
    try (ApplicationContext _ = context("", Map.of())) {
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  @Test
  void disabledSelfMonitoringLeavesTheSdkUntouchedDespiteADsn() {
    try (WebhookSink ingest = WebhookSink.start();
        ApplicationContext _ = context(dsnOf(ingest), Map.of("ARGUSLOG_ENABLED", "false"))) {
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  @Test
  void anInvalidDsnLogsOneWarningWithoutItsValueAndTheWorkerStarts() {
    PrintStream console = System.out;
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
    try (ApplicationContext context = context("fake-marker-dsn", Map.of())) {
      assertThat(context.isRunning()).isTrue();
      assertThat(Arguslog.getClient()).isNull();
    } finally {
      System.setOut(console);
    }

    assertThat(output.toString(StandardCharsets.UTF_8))
        .containsOnlyOnce("Arguslog did not start")
        .doesNotContain("fake-marker-dsn");
  }

  @Test
  void onlyErrorsAreReportedByDefault() throws Exception {
    assertThat(reportedLevelWith(null)).isEqualTo("ERROR");
  }

  @Test
  void theLogLevelVariableSetsWhatIsReported() throws Exception {
    assertThat(reportedLevelWith("WARN")).isEqualTo("WARN");
  }

  @Test
  void aMalformedDatabaseUrlIsReportedOnceWithoutItsPassword(@TempDir Path directory)
      throws IOException, InterruptedException {
    assertFailedStartReportedWithoutPassword(
        "DATABASE_URL",
        "postgresql://arguslog:" + MARKER_PASSWORD + "@localhost:5432/arguslog",
        directory);
  }

  @Test
  void aMalformedRedisUrlIsReportedOnceWithoutItsPassword(@TempDir Path directory)
      throws IOException, InterruptedException {
    assertFailedStartReportedWithoutPassword(
        "REDIS_URL", "redis://:" + MARKER_PASSWORD + "@cache host:6379", directory);
  }

  @Test
  void aDatabasePasswordWithASlashIsNotReported(@TempDir Path directory)
      throws IOException, InterruptedException {
    assertFailedStartReportedWithoutPassword(
        "DATABASE_URL",
        "postgresql://arguslog:fake/" + MARKER_PASSWORD + "@localhost:5432/arguslog",
        directory);
  }

  @Test
  void aRedisPasswordWithASpaceIsNotReported(@TempDir Path directory)
      throws IOException, InterruptedException {
    assertFailedStartReportedWithoutPassword(
        "REDIS_URL", "redis://:fake " + MARKER_PASSWORD + "@cache:6379", directory);
  }

  private static void assertFailedStartReportedWithoutPassword(
      String variable, String malformedUrl, Path directory)
      throws IOException, InterruptedException {
    try (WebhookSink ingest = WebhookSink.start()) {
      Map<String, String> environment =
          new HashMap<>(Map.of("PORT", "0", "ARGUSLOG_DSN", dsnOf(ingest)));
      environment.put(variable, malformedUrl);
      Path output = directory.resolve("worker.log");

      int exitCode = runWorker(output, environment);

      assertThat(exitCode).as(Files.readString(output)).isEqualTo(1);
      assertThat(ingest.at("/api/7/events"))
          .singleElement()
          .satisfies(
              delivery ->
                  assertThat(delivery.body())
                      .contains("framework-log", "[Filtered]")
                      .doesNotContain(MARKER_PASSWORD));
    }
  }

  private static ApplicationContext context(String dsn, Map<String, String> extra) {
    Map<String, String> settings =
        new HashMap<>(
            Map.of(
                "ARGUSLOG_DSN", dsn,
                "DATABASE_URL", "jdbc:postgresql://127.0.0.1:1/arguslog",
                "REDIS_URL", "redis://127.0.0.1:1",
                "ARGUSLOG_WORKER_STREAM_ENABLED", "false",
                "ARGUSLOG_WORKER_ALERTS_STREAM_ENABLED", "false"));
    settings.putAll(extra);
    return WorkerContexts.builder(settings).start();
  }

  /** Loads the worker's shipped logback.xml; a system property stands in for the variable. */
  private Object reportedLevelWith(String level) throws Exception {
    URL shipped =
        Collections.list(getClass().getClassLoader().getResources("logback.xml")).stream()
            .filter(url -> !url.toString().contains("/services/ingest/"))
            .findFirst()
            .orElseThrow();
    Class<?> contextType = Class.forName("ch.qos.logback.classic.LoggerContext");
    Object logging = contextType.getConstructor().newInstance();
    try {
      if (level != null) {
        System.setProperty("ARGUSLOG_LOG_LEVEL", level);
      }
      Class<?> configuratorType = Class.forName("ch.qos.logback.classic.joran.JoranConfigurator");
      Object configurator = configuratorType.getConstructor().newInstance();
      configuratorType
          .getMethod("setContext", Class.forName("ch.qos.logback.core.Context"))
          .invoke(configurator, logging);
      configuratorType.getMethod("doConfigure", URL.class).invoke(configurator, shipped);
      Object root = contextType.getMethod("getLogger", String.class).invoke(logging, "ROOT");
      Object appender =
          root.getClass().getMethod("getAppender", String.class).invoke(root, "ARGUSLOG");
      return appender.getClass().getMethod("getMinLevel").invoke(appender);
    } finally {
      contextType.getMethod("stop").invoke(logging);
      System.clearProperty("ARGUSLOG_LOG_LEVEL");
    }
  }

  /**
   * The real main class in its own process, where a failed start is logged and ends it. Ingest is
   * left off the class path, as it is in production.
   */
  private static int runWorker(Path output, Map<String, String> environment)
      throws IOException, InterruptedException {
    String classpath =
        Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
            .filter(entry -> !entry.contains("/services/ingest/"))
            .collect(Collectors.joining(File.pathSeparator));
    ProcessBuilder builder =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                classpath,
                WorkerApplication.class.getName())
            .redirectErrorStream(true)
            .redirectOutput(output.toFile());
    builder.environment().clear();
    builder.environment().putAll(environment);
    Process process = builder.start();
    try {
      assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("the worker exited").isTrue();
      return process.exitValue();
    } finally {
      process.destroyForcibly();
    }
  }

  private static String dsnOf(WebhookSink ingest) {
    return "arguslog://test-public-key@" + URI.create(ingest.url("/")).getAuthority() + "/api/7";
  }
}

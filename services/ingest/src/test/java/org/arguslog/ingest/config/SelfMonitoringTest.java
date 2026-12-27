package org.arguslog.ingest.config;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.server.EmbeddedServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.arguslog.ingest.characterisation.support.MicronautIngestLauncher;
import org.arguslog.sdk.Arguslog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class SelfMonitoringTest {

  private static final Duration DEADLINE = Duration.ofSeconds(10);

  private final WireMockServer ingest = new WireMockServer(wireMockConfig().dynamicPort());

  @AfterEach
  void stop() {
    Arguslog.close();
    ingest.stop();
  }

  @Test
  void errorLogReachesTheConfiguredIngest() throws InterruptedException {
    ingest.start();
    ingest.stubFor(post(urlEqualTo("/api/7/events")).willReturn(aResponse().withStatus(202)));
    Map<String, String> variables =
        Map.of(
            "ARGUSLOG_DSN", "arguslog://self-key@localhost:" + ingest.port() + "/api/7",
            "ARGUSLOG_ENVIRONMENT", "self-test",
            "ARGUSLOG_RELEASE", "1.2.3");

    try (EmbeddedServer server = start(variables)) {
      assertThat(server.isRunning()).isTrue();
      LoggerFactory.getLogger(SelfMonitoringTest.class).error("self-monitoring marker");

      Instant deadline = Instant.now().plus(DEADLINE);
      while (ingest.getAllServeEvents().isEmpty() && Instant.now().isBefore(deadline)) {
        Thread.sleep(50);
      }
    }

    ingest.verify(
        postRequestedFor(urlEqualTo("/api/7/events"))
            .withHeader("X-Arguslog-Auth", equalTo("Arguslog DSN self-key")));
    assertThat(ingest.getAllServeEvents().getFirst().getRequest().getBodyAsString())
        .contains("self-monitoring marker", "self-test", "1.2.3");
    assertThat(Arguslog.getClient()).isNotNull();
  }

  @Test
  void invalidDsnLogsOneWarningWithoutItsValueAndTheServiceStarts() {
    PrintStream console = System.out;
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    System.setOut(new PrintStream(output, true, StandardCharsets.UTF_8));
    try {
      assertNothingInitialised(Map.of("ARGUSLOG_DSN", "fake-marker-dsn"));
    } finally {
      System.setOut(console);
    }

    assertThat(output.toString(StandardCharsets.UTF_8))
        .containsOnlyOnce("Arguslog did not start")
        .doesNotContain("fake-marker-dsn");
  }

  @Test
  void failedStartIsReportedOnceWithoutTheDatabasePassword(@TempDir Path directory)
      throws IOException, InterruptedException {
    ingest.start();
    ingest.stubFor(post(urlEqualTo("/api/7/events")).willReturn(aResponse().withStatus(202)));
    Path output = directory.resolve("ingest.log");

    int exitCode =
        runIngest(
            output,
            Map.of(
                "PORT", "0",
                "ARGUSLOG_DSN", "arguslog://self-key@localhost:" + ingest.port() + "/api/7",
                "DATABASE_URL",
                    "postgresql://arguslog:fake-marker-password@localhost:5432/arguslog"));

    assertThat(exitCode).as(Files.readString(output)).isEqualTo(1);
    assertThat(ingest.getAllServeEvents())
        .singleElement()
        .satisfies(
            report ->
                assertThat(report.getRequest().getBodyAsString())
                    .contains("framework-log", "[Filtered]")
                    .doesNotContain("fake-marker-password"));
  }

  @Test
  void absentDsnInitialisesNothing() {
    assertNothingInitialised(Map.of());
  }

  @Test
  void emptyDsnInitialisesNothing() {
    assertNothingInitialised(Map.of("ARGUSLOG_DSN", ""));
  }

  @Test
  void blankDsnInitialisesNothing() {
    assertNothingInitialised(Map.of("ARGUSLOG_DSN", "   "));
  }

  @Test
  void disabledReportingIgnoresTheDsn() {
    assertNothingInitialised(
        Map.of("ARGUSLOG_DSN", "arguslog://key@localhost:1/api/1", "ARGUSLOG_ENABLED", "false"));
  }

  private static void assertNothingInitialised(Map<String, String> variables) {
    try (EmbeddedServer server = start(variables)) {
      assertThat(server.isRunning()).isTrue();
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  /** The real main class in its own process, where a failed start is logged and ends it. */
  private static int runIngest(Path output, Map<String, String> environment)
      throws IOException, InterruptedException {
    ProcessBuilder builder =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                "org.arguslog.ingest.IngestApplication")
            .redirectErrorStream(true)
            .redirectOutput(output.toFile());
    builder.environment().clear();
    builder.environment().putAll(environment);
    Process process = builder.start();
    try {
      assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("ingest exited").isTrue();
      return process.exitValue();
    } finally {
      process.destroyForcibly();
    }
  }

  private static EmbeddedServer start(Map<String, String> variables) {
    Map<String, String> settings = new HashMap<>(variables);
    settings.put("PORT", "-1");
    return ApplicationContext.builder()
        .environmentVariableIncludes("NONE")
        .propertySources(MicronautIngestLauncher.environmentVariables(settings))
        .start()
        .getBean(EmbeddedServer.class)
        .start();
  }
}

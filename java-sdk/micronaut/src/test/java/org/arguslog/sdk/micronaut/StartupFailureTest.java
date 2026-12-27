package org.arguslog.sdk.micronaut;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.Map;
import org.arguslog.sdk.micronaut.testsupport.EventSink;
import org.arguslog.sdk.micronaut.testsupport.ForkedJvm;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StartupFailureTest {

  private final EventSink sink = new EventSink(Duration.ofMillis(200));

  @AfterEach
  void stopSink() {
    sink.close();
  }

  @ParameterizedTest
  @ValueSource(strings = {"context", "startup-event"})
  void reportsContextFailure(String failure) {
    ForkedJvm.Result result = runFailingWith(failure);

    assertFailedStartupReportedOnce(result, failure);
  }

  @Test
  void reportsServerStartupFailure() {
    ForkedJvm.Result result = runFailingWith("server-startup");

    assertFailedStartupReportedOnce(result, "server-startup");
  }

  @Test
  void reportsPortInUse() throws IOException {
    try (ServerSocket occupied = new ServerSocket(0)) {
      ForkedJvm.Result result =
          ForkedJvm.run(
              StartupApp.class,
              "--arguslog.dsn=" + sink.dsn(),
              "--micronaut.server.port=" + occupied.getLocalPort());

      assertFailedStartupReportedOnce(result, "BindException");
    }
  }

  @Test
  void reportsStartupFailureWithDsnFromEnvironment() {
    ForkedJvm.Result result;
    try (ForkedJvm jvm =
        ForkedJvm.start(
            StartupApp.class,
            path -> true,
            Map.of("ARGUSLOG_DSN", sink.dsn()),
            "--test.fail=context",
            "--micronaut.server.port=-1")) {
      result = jvm.awaitExit();
    }

    assertFailedStartupReportedOnce(result, "context");
  }

  @Test
  void reportsPreDestroyFailure() {
    try (ForkedJvm jvm =
        ForkedJvm.start(
            StartupApp.class,
            path -> true,
            Map.of(),
            "--arguslog.dsn=" + sink.dsn(),
            "--test.fail=pre-destroy",
            "--micronaut.server.port=-1")) {
      jvm.awaitOutput("STARTED");

      jvm.terminate();
      jvm.awaitExit();
    }

    assertThat(sink.events())
        .singleElement()
        .satisfies(event -> assertThat(event.stack()).contains("pre-destroy"));
  }

  @Test
  void deliversQueuedEventsWhenTheProcessEnds() {
    ForkedJvm.Result result = ForkedJvm.run(HookProbe.class, "queued-at-exit", sink.dsn());

    assertThat(result.exitCode()).isZero();
    assertThat(sink.events())
        .extracting(EventSink.Event::message)
        .containsExactly("queued-0", "queued-1", "queued-2", "queued-3", "queued-4");
  }

  private ForkedJvm.Result runFailingWith(String failure) {
    return ForkedJvm.run(
        StartupApp.class,
        "--arguslog.dsn=" + sink.dsn(),
        "--test.fail=" + failure,
        "--micronaut.server.port=-1");
  }

  private void assertFailedStartupReportedOnce(ForkedJvm.Result result, String failure) {
    assertThat(result.exitCode()).as(result.output()).isEqualTo(1);
    assertThat(sink.events())
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.stack()).contains(failure);
              assertThat(event.tag("framework")).isEqualTo("micronaut");
              assertThat(event.tag("integration")).isEqualTo("framework-log");
            });
  }
}

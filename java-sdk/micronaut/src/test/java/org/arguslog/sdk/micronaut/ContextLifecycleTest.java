package org.arguslog.sdk.micronaut;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.micronaut.testsupport.EventSink;
import org.arguslog.sdk.micronaut.testsupport.ForkedJvm;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ContextLifecycleTest {

  private final EventSink sink = new EventSink();

  @AfterEach
  void stopSink() {
    sink.close();
  }

  @Test
  void closingOneContextKeepsCapturingInAnother() {
    try (TestApp first = TestApp.reportingTo(sink, "routes")) {
      TestApp.reportingTo(sink, "background").close();

      first.get("/routes/blocking");
      sink.awaitAny();
    }

    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(event -> assertThat(event.message()).isEqualTo("blocking"));
  }

  @Test
  void stoppingContextDeliversQueuedEvents() {
    try (EventSink slow = new EventSink(Duration.ofMillis(100))) {
      TestApp app = TestApp.reportingTo(slow, "background");
      for (int index = 0; index < 5; index++) {
        Arguslog.captureException(new TestFailure("queued-" + index));
      }

      app.close();

      assertThat(slow.events()).hasSize(5);
    }
  }

  @Test
  void stoppingContextAfterTheClientWasClosedDoesNotThrow() {
    TestApp app = TestApp.reportingTo(sink, "background");
    Arguslog.close();

    assertThatCode(DeliveryOnStop::deliverQueued).doesNotThrowAnyException();
    app.close();
  }

  @Test
  void startsWithoutHttpServer() {
    ForkedJvm.Result result =
        ForkedJvm.runWithout(
            "micronaut-http-server", HookProbe.class, "no-http-server", sink.dsn());

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(result.output()).contains("STARTED true").contains("PRESENT false");
    assertThat(sink.events())
        .singleElement()
        .satisfies(event -> assertThat(event.tag("integration")).isEqualTo("uncaught-thread"));
  }

  @Test
  void capturesRouteErrorsWithoutLogback() {
    ForkedJvm.Result result =
        ForkedJvm.runWithout("logback", HookProbe.class, "no-logback", sink.dsn());

    assertThat(result.exitCode()).as(result.output()).isZero();
    assertThat(result.output()).contains("STATUS 500").contains("PRESENT false");
    assertThat(sink.events())
        .extracting(event -> event.tag("integration"))
        .containsExactly("http-server", "uncaught-thread");
  }
}

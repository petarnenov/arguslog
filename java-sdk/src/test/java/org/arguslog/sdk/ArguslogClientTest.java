package org.arguslog.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.Duration;
import java.util.List;
import org.arguslog.sdk.testsupport.EventSink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ArguslogClientTest {

  private static final Duration LONG_FLUSH = Duration.ofSeconds(30);
  private static final Duration DEADLINE = Duration.ofSeconds(10);
  private static final String SENTINEL = "sentinel";
  private static final String TOP_EMAIL = "top.person@example.com";
  private static final String CAUSE_EMAIL = "cause.person@example.com";

  private EventSink sink;

  @AfterEach
  void tearDown() {
    if (sink != null) {
      sink.release();
    }
    Arguslog.close();
    if (sink != null) {
      sink.close();
    }
  }

  @Nested
  class Delivery {

    @Test
    void flushWaitsForEventInFlight() throws InterruptedException {
      ArguslogClient client = start(EventSink.holdingFirstResponse(), options());
      client.captureMessage("in flight", Level.ERROR);
      sink.awaitEvents(1);
      Thread flushing = new Thread(client::flush);
      flushing.start();

      // The queue is already empty here; a flush that only watches it returns at once.
      boolean returnedEarly = flushing.join(Duration.ofMillis(300));
      sink.release();

      assertThat(returnedEarly).isFalse();
      assertThat(flushing.join(DEADLINE)).isTrue();
    }

    @Test
    void flushGivesUpAfterItsTimeout() {
      ArguslogClient client =
          start(EventSink.holdingFirstResponse(), options().flushTimeout(Duration.ofMillis(100)));
      client.captureMessage("in flight", Level.ERROR);
      sink.awaitEvents(1);

      assertTimeoutPreemptively(Duration.ofSeconds(3), client::flush);
    }

    @Test
    void flushDoesNotWaitForDroppedEvents() {
      ArguslogClient client = start(EventSink.holdingFirstResponse(), options().maxQueueSize(1));
      client.captureMessage("in flight", Level.ERROR);
      sink.awaitEvents(1);
      client.captureMessage("queued", Level.ERROR);
      client.captureMessage("dropped", Level.ERROR);
      sink.release();

      assertTimeoutPreemptively(DEADLINE, client::flush);

      assertThat(sink.events())
          .extracting(event -> event.path("message").asText())
          .containsExactly("in flight", "queued");
    }

    @Test
    void closeDeliversEventsStillQueuedWhenTheFlushTimesOut() {
      start(EventSink.holdingFirstResponse(), options().flushTimeout(Duration.ofMillis(100)));
      Arguslog.captureMessage("in flight", Level.ERROR);
      sink.awaitEvents(1);
      Arguslog.captureMessage("queued", Level.ERROR);

      Arguslog.close();

      assertThat(sink.awaitEvents(2).get(1).path("message").asText()).isEqualTo("queued");
    }
  }

  @Nested
  class UnhandledAndExplicitCapture {

    @Test
    void explicitCaptureAlwaysSends() {
      start(EventSink.accepting(), options());
      Throwable error = new IllegalStateException("explicit");

      Arguslog.captureUnhandled(error, null);
      assertThat(Arguslog.captureException(error)).isNotNull();
      assertThat(Arguslog.captureException(error, ArguslogContext.empty())).isNotNull();

      assertThat(deliveredTypes())
          .containsExactly(
              "java.lang.IllegalStateException",
              "java.lang.IllegalStateException",
              "java.lang.IllegalStateException",
              SENTINEL);
    }

    @Test
    void unhandledCaptureSkipsRecentlyCaptured() {
      start(EventSink.accepting(), options());
      Throwable explicit = new IllegalStateException("explicit");
      Throwable unhandled = new IllegalArgumentException("unhandled");

      Arguslog.captureException(explicit);
      assertThat(Arguslog.captureUnhandled(explicit, null)).isNull();
      assertThat(Arguslog.captureUnhandled(unhandled, null)).isNotNull();
      assertThat(Arguslog.captureUnhandled(unhandled, null)).isNull();
      assertThat(Arguslog.captureUnhandled(new RuntimeException(unhandled), null)).isNull();

      assertThat(deliveredTypes())
          .containsExactly(
              "java.lang.IllegalStateException", "java.lang.IllegalArgumentException", SENTINEL);
    }

    @Test
    void unhandledCaptureCarriesTheContext() {
      start(EventSink.accepting(), options());
      ArguslogContext context =
          ArguslogContext.empty().withLevel(Level.FATAL).withTag("framework", "test");

      String eventId = Arguslog.captureUnhandled(new IllegalStateException(), context);

      JsonNode event = sink.awaitEvents(1).get(0);
      assertThat(event.path("eventId").asText()).isEqualTo(eventId);
      assertThat(event.path("level").asText()).isEqualTo("fatal");
      assertThat(event.path("tags").path("framework").asText()).isEqualTo("test");
    }

    @Test
    void explicitCaptureRestartsTheDeduplicationWindow() {
      start(EventSink.accepting(), options());
      Throwable error = new IllegalStateException();
      Arguslog.captureException(error);
      letPass(Duration.ofMillis(700));
      Arguslog.captureException(error);

      // More than the 1 s window after the first capture, less than it after the second.
      letPass(Duration.ofMillis(500));

      assertThat(Arguslog.captureUnhandled(error, null)).isNull();
    }

    // The client reads the system clock, so the time has to pass for real.
    private void letPass(Duration time) {
      await().pollDelay(time).until(() -> true);
    }

    @Test
    void nullIsIgnored() {
      ArguslogClient client = start(EventSink.accepting(), options());

      assertThat(client.captureException(null, null)).isNull();
      assertThat(client.captureUnhandled(null, null)).isNull();
      assertThat(Arguslog.captureException(null)).isNull();
      assertThat(Arguslog.captureUnhandled(null, null)).isNull();

      assertThat(deliveredTypes()).containsExactly(SENTINEL);
    }

    @Test
    void facadeIsANoOpWithoutAClient() {
      assertThat(Arguslog.captureException(new IllegalStateException())).isNull();
      assertThat(Arguslog.captureUnhandled(new IllegalStateException(), null)).isNull();
      assertThat(Arguslog.captureMessage("ignored", Level.ERROR)).isNull();
    }
  }

  @Nested
  class HostileThrowables {

    @Test
    void throwingGetMessageDoesNotEscape() {
      start(EventSink.accepting(), options());

      assertThat(Arguslog.captureException(throwingGetMessage(new RuntimeException()))).isNull();
      assertThat(Arguslog.captureUnhandled(throwingGetMessage(new AssertionError()), null))
          .isNull();

      assertThat(deliveredTypes()).containsExactly(SENTINEL);
    }

    @Test
    void throwingGetCauseDoesNotEscape() {
      start(EventSink.accepting(), options());
      // Deduplication walks the cause chain only when something was captured before.
      Arguslog.captureException(new IllegalStateException());

      assertThat(Arguslog.captureException(throwingGetCause())).isNull();
      assertThat(Arguslog.captureUnhandled(throwingGetCause(), null)).isNull();

      assertThat(deliveredTypes()).containsExactly("java.lang.IllegalStateException", SENTINEL);
    }

    @Test
    void debugLogNamesOnlyTheFailureClass() {
      start(EventSink.accepting(), options().debug(true));

      String log =
          standardErrorOf(
              () -> Arguslog.captureException(throwingGetMessage(new RuntimeException())));

      assertThat(log)
          .contains("java.lang.UnsupportedOperationException")
          .doesNotContain("secret detail");
    }

    private Throwable throwingGetMessage(Throwable cause) {
      return new RuntimeException(cause) {
        @Override
        public String getMessage() {
          throw new UnsupportedOperationException("secret detail");
        }
      };
    }

    private Throwable throwingGetCause() {
      return new RuntimeException() {
        @Override
        public synchronized Throwable getCause() {
          throw new UnsupportedOperationException("secret detail");
        }
      };
    }
  }

  @Nested
  class Scrubbing {

    @Test
    void scrubsMessagesInRawStackAndCauses() {
      start(EventSink.accepting(), options());

      Arguslog.captureException(errorWithEmails());

      JsonNode exception = sink.awaitEvents(1).get(0).at("/exception/values/0");
      assertThat(exception.path("value").asText()).isEqualTo("user [Filtered]");
      assertThat(exception.at("/stacktrace/raw").asText())
          .contains("user [Filtered]", "Caused by: java.lang.IllegalArgumentException")
          .doesNotContain(TOP_EMAIL, CAUSE_EMAIL);
    }

    @Test
    void keepsStackTextWhenScrubbingIsOff() {
      start(EventSink.accepting(), options().scrubbingEnabled(false));

      Arguslog.captureException(errorWithEmails());

      assertThat(sink.awaitEvents(1).get(0).at("/exception/values/0/stacktrace/raw").asText())
          .contains(TOP_EMAIL, CAUSE_EMAIL);
    }

    private Throwable errorWithEmails() {
      return new IllegalStateException(
          "user " + TOP_EMAIL, new IllegalArgumentException("cause " + CAUSE_EMAIL));
    }
  }

  @Test
  void transportFailureIsLoggedByClassOnlyAndDoesNotBlockFlush() {
    String dsn;
    try (EventSink stopped = EventSink.accepting()) {
      dsn = stopped.dsn();
    }
    Arguslog.init(ArguslogOptions.builder().dsn(dsn).flushTimeout(LONG_FLUSH).debug(true).build());

    String log =
        standardErrorOf(
            () -> {
              Arguslog.captureMessage("unreachable", Level.ERROR);
              assertTimeoutPreemptively(DEADLINE, () -> Arguslog.getClient().flush());
            });

    assertThat(log)
        .contains("transport error: java.net.ConnectException")
        .doesNotContain("127.0.0.1", "fake-");
  }

  private static ArguslogOptions.Builder options() {
    return ArguslogOptions.builder().flushTimeout(LONG_FLUSH);
  }

  private ArguslogClient start(EventSink target, ArguslogOptions.Builder options) {
    sink = target;
    Arguslog.init(options.dsn(sink.dsn()).build());
    return Arguslog.getClient();
  }

  /** Exception type, or message, of every event up to and including a sentinel sent last. */
  private List<String> deliveredTypes() {
    Arguslog.captureMessage(SENTINEL, Level.INFO);
    Arguslog.getClient().flush();
    return sink.events().stream()
        .map(
            event ->
                event.has("message")
                    ? event.path("message").asText()
                    : event.at("/exception/values/0/type").asText())
        .toList();
  }

  private static String standardErrorOf(Runnable action) {
    PrintStream original = System.err;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setErr(new PrintStream(captured, true));
    try {
      action.run();
    } finally {
      System.setErr(original);
    }
    return captured.toString();
  }
}

package org.arguslog.sdk.micronaut;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.scheduling.TaskExecutors;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;
import org.arguslog.sdk.micronaut.testsupport.EventSink;
import org.arguslog.sdk.micronaut.testsupport.ForkedJvm;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UncaughtErrorCaptureTest {

  private final EventSink sink = new EventSink();

  @AfterEach
  void stopSink() {
    sink.close();
  }

  @ParameterizedTest
  @ValueSource(strings = {"platform-thread", "virtual-thread", "executor-execute"})
  void reportsUncaughtError(String kind) throws Exception {
    Runnable failing =
        () -> {
          throw new TestFailure(kind);
        };
    try (TestApp app = TestApp.reportingTo(sink, "background")) {
      switch (kind) {
        case "platform-thread" -> Thread.ofPlatform().start(failing).join();
        case "virtual-thread" -> Thread.ofVirtual().start(failing).join();
        default ->
            app.context()
                .getBean(ExecutorService.class, Qualifiers.byName(TaskExecutors.IO))
                .execute(failing);
      }
      sink.awaitAny();
    }

    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.message()).isEqualTo(kind);
              assertThat(event.level()).isEqualTo("fatal");
              assertThat(event.tag("framework")).isEqualTo("micronaut");
              assertThat(event.tag("integration")).isEqualTo("uncaught-thread");
            });
  }

  @Test
  void callsPreviousHandler() {
    ForkedJvm.Result result = ForkedJvm.run(HookProbe.class, "previous-handler", sink.dsn());

    assertThat(result.output()).contains("PREVIOUS-HANDLER saw probe-thread");
    assertThat(sink.events())
        .singleElement()
        .satisfies(event -> assertThat(event.tag("integration")).isEqualTo("uncaught-thread"));
  }

  @Test
  void printsTheTraceWhenThereWasNoPreviousHandler() {
    ForkedJvm.Result result = ForkedJvm.run(HookProbe.class, "uncaught", sink.dsn());

    assertThat(result.output())
        .contains("Exception in thread \"probe-thread\" ")
        .contains("TestFailure: uncaught-in-probe");
    assertThat(sink.events()).hasSize(1);
  }

  @Test
  void installsOnceWhenHandlerIsReplaced() {
    ForkedJvm.Result result = ForkedJvm.run(HookProbe.class, "replaced-handler", sink.dsn());

    assertThat(result.output())
        .contains("APPLICATION-HANDLER-KEPT true")
        .contains("ARGUSLOG-APPENDERS 1");
    assertThat(sink.events()).extracting(EventSink.Event::message).containsExactly("framework");
  }

  @Test
  void callsPreviousHandlerWhenCapturingFails() {
    List<Throwable> handled = new ArrayList<>();
    BiConsumer<Thread, Throwable> previous = (thread, error) -> handled.add(error);
    TestFailure unreadable =
        new TestFailure("unreadable") {
          private static final long serialVersionUID = 1L;

          @Override
          public synchronized Throwable getCause() {
            throw new AssertionError("no cause");
          }
        };
    try (ApplicationContext context = ApplicationContext.run(Map.of("arguslog.dsn", sink.dsn()))) {
      assertThat(context.isRunning()).isTrue();
      new UncaughtErrorReporter(previous::accept)
          .uncaughtException(Thread.currentThread(), unreadable);
    }

    assertThat(handled).containsExactly(unreadable);
    assertThat(sink.settledEvents()).isEmpty();
  }
}

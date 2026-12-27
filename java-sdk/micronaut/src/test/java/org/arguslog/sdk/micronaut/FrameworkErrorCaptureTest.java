package org.arguslog.sdk.micronaut;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micronaut.logging.LoggingSystem;
import io.netty.channel.EventLoopGroup;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.arguslog.sdk.logback.ArguslogLogbackAppender;
import org.arguslog.sdk.micronaut.testsupport.EventSink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

class FrameworkErrorCaptureTest {

  private static final String TASK_LOGGER = "io.micronaut.scheduling.DefaultTaskExceptionHandler";

  private final EventSink sink = new EventSink();

  @AfterEach
  void stopSink() {
    sink.close();
  }

  @ParameterizedTest
  @ValueSource(strings = {"json", "sse", "file"})
  void reportsErrorAfterResponseStarted(String kind) {
    try (TestApp app = TestApp.reportingTo(sink, "streams")) {
      app.get("/late/" + kind);
      sink.awaitAny();
    }

    assertOneFrameworkEvent(
        "late-failure", "io.micronaut.http.server.netty.handler.PipeliningServerHandler");
  }

  @Test
  void reportsHttp2StreamError() throws Exception {
    try (TestApp app =
            TestApp.start(
                "streams",
                Map.of("arguslog.dsn", sink.dsn(), "micronaut.server.http-version", "2.0"));
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).build()) {
      HttpResponse<Void> upgrade =
          client.send(
              HttpRequest.newBuilder(app.uri("/no-such-route")).build(),
              HttpResponse.BodyHandlers.discarding());
      assertThat(upgrade.version()).isEqualTo(HttpClient.Version.HTTP_2);
      client
          .sendAsync(
              HttpRequest.newBuilder(app.uri("/late/json")).timeout(Duration.ofSeconds(20)).build(),
              HttpResponse.BodyHandlers.discarding())
          .handle((response, failure) -> null)
          .get(20, TimeUnit.SECONDS);
      sink.awaitAny();
    }

    assertOneFrameworkEvent(
        "late-failure", "io.micronaut.http.server.netty.handler.Http2ServerHandler");
  }

  @Test
  void reportsWebSocketError() throws Exception {
    try (TestApp app = TestApp.reportingTo(sink, "background");
        HttpClient client = HttpClient.newHttpClient()) {
      WebSocket socket =
          client
              .newWebSocketBuilder()
              .buildAsync(
                  URI.create("ws://127.0.0.1:" + app.port() + "/socket"),
                  new WebSocket.Listener() {})
              .get(20, TimeUnit.SECONDS);
      socket.sendText("hello", true).get(20, TimeUnit.SECONDS);
      sink.awaitAny();
      socket.abort();
      // Micronaut logs an error of its own when the context stops before the session has ended.
      assertThat(app.bean(BackgroundTestBeans.ClosedSocket.class).await()).isTrue();
    }

    assertOneFrameworkEvent(
        "websocket", "io.micronaut.http.server.netty.websocket.NettyServerWebSocketHandler");
  }

  @Test
  void reportsScheduledError() {
    try (TestApp app = TestApp.reportingTo(sink, "scheduled")) {
      assertThat(app.context().isRunning()).isTrue();
      sink.awaitAny();
    }

    assertOneFrameworkEvent("scheduled", "io.micronaut.scheduling.DefaultTaskExceptionHandler");
  }

  @Test
  void reportsAsyncVoidError() {
    reportsBackgroundError(
        "async-void",
        "io.micronaut.scheduling.TaskExecutors",
        app -> app.bean(BackgroundTestBeans.AsyncWork.class).asyncVoid());
  }

  @Test
  void reportsAsyncMonoError() {
    reportsBackgroundError(
        "async-mono",
        "reactor.core.publisher.Operators",
        app -> app.bean(BackgroundTestBeans.AsyncWork.class).asyncMono().subscribe());
  }

  @Test
  void reportsAsyncListenerError() {
    reportsBackgroundError(
        "async-listener",
        "io.micronaut.scheduling.TaskExecutors",
        app -> app.bean(BackgroundTestBeans.AsyncWork.class).publishJob());
  }

  @Test
  void reportsEventLoopError() {
    reportsBackgroundError(
        "event-loop",
        "io.netty.util.concurrent.AbstractEventExecutor",
        app ->
            app.bean(EventLoopGroup.class)
                .next()
                .execute(
                    () -> {
                      throw new TestFailure("event-loop");
                    }));
  }

  @ParameterizedTest
  @CsvSource({
    "io.micronaut.http.server.netty.RoutingInBoundHandler, ERROR",
    "io.micronaut.http.server.netty.handler.PipeliningServerHandler, WARN",
    "io.micronaut.http.server.netty.handler.Http2ServerHandler, WARN",
    "io.micronaut.http.server.netty.websocket.NettyServerWebSocketHandler, ERROR",
    "io.micronaut.scheduling.DefaultTaskExceptionHandler, ERROR",
    "io.micronaut.scheduling.TaskExecutors, ERROR",
    "io.micronaut.runtime.Micronaut, ERROR",
    "io.netty.util.concurrent.AbstractEventExecutor, WARN",
    "io.micronaut.context.DefaultBeanContext, WARN",
    "reactor.core.publisher.Operators, ERROR"
  })
  void reportsThrowableFromLastResortLoggerAtItsLevel(String logger, String level) {
    try (TestApp app = TestApp.reportingTo(sink, "background")) {
      assertThat(app.context().isRunning()).isTrue();
      org.slf4j.event.Level lastResort = org.slf4j.event.Level.valueOf(level);
      org.slf4j.event.Level below =
          lastResort == org.slf4j.event.Level.ERROR
              ? org.slf4j.event.Level.WARN
              : org.slf4j.event.Level.INFO;
      LoggerFactory.getLogger(logger)
          .atLevel(below)
          .setCause(new TestFailure("below-level"))
          .log("ignored");
      LoggerFactory.getLogger(logger).atLevel(lastResort).log("no throwable");
      LoggerFactory.getLogger(logger + ".Child").error("child", new TestFailure("child-logger"));
      LoggerFactory.getLogger(logger)
          .atLevel(lastResort)
          .setCause(new TestFailure("last-resort"))
          .log("given up");
    }

    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.message()).isEqualTo("last-resort");
              assertThat(event.level()).isEqualTo("error");
              assertThat(event.tag("logger")).isEqualTo(logger);
              assertThat(event.tag("integration")).isEqualTo("framework-log");
              assertThat(event.tag("framework")).isEqualTo("micronaut");
              assertThat(event.tag("http.method")).isNull();
            });
  }

  @Test
  void survivesLogbackReset() {
    ListAppender<ILoggingEvent> removedByReset = new ListAppender<>();
    Logger logger = (Logger) LoggerFactory.getLogger(TASK_LOGGER);
    try (TestApp app = TestApp.reportingTo(sink, "background")) {
      removedByReset.setName("removed-by-reset");
      removedByReset.start();
      logger.addAppender(removedByReset);

      app.bean(LoggingSystem.class).refresh();

      assertThat(logger.getAppender("removed-by-reset")).as("Logback was reset").isNull();
      app.bean(BackgroundTestBeans.AsyncWork.class).asyncVoid();
      sink.awaitAny();
    }

    assertOneFrameworkEvent("async-void", "io.micronaut.scheduling.TaskExecutors");
  }

  @Test
  void capturesWhenLoggerLevelsAreConfigured() {
    try (TestApp app =
        TestApp.start(
            "background",
            Map.of("arguslog.dsn", sink.dsn(), "logger.levels.org.arguslog.test", "DEBUG"))) {
      app.bean(BackgroundTestBeans.AsyncWork.class).asyncVoid();
      sink.awaitAny();
    }

    assertOneFrameworkEvent("async-void", "io.micronaut.scheduling.TaskExecutors");
  }

  @Test
  void rootAppenderDoesNotDuplicate() {
    Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    ArguslogLogbackAppender appender = new ArguslogLogbackAppender();
    appender.setContext(root.getLoggerContext());
    appender.start();
    root.setLevel(Level.WARN);
    try (TestApp app = TestApp.reportingTo(sink, "routes")) {
      root.addAppender(appender);

      app.get("/routes/blocking");
      sink.awaitAny();
    } finally {
      root.detachAppender(appender);
    }

    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(event -> assertThat(event.message()).isEqualTo("blocking"));
  }

  @Test
  void rootAppenderDoesNotDuplicateBackgroundError() {
    Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    ArguslogLogbackAppender appender = new ArguslogLogbackAppender();
    appender.setContext(root.getLoggerContext());
    appender.start();
    try (TestApp app = TestApp.reportingTo(sink, "background")) {
      root.addAppender(appender);

      app.bean(BackgroundTestBeans.AsyncWork.class).asyncVoid();
      sink.awaitAny();
    } finally {
      root.detachAppender(appender);
    }

    assertThat(sink.settledEvents()).hasSize(1);
  }

  private void reportsBackgroundError(String failure, String logger, Consumer<TestApp> trigger) {
    try (TestApp app = TestApp.reportingTo(sink, "background")) {
      trigger.accept(app);
      sink.awaitAny();
    }

    assertOneFrameworkEvent(failure, logger);
  }

  private void assertOneFrameworkEvent(String failure, String logger) {
    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.stack()).contains(failure);
              assertThat(event.level()).isEqualTo("error");
              assertThat(event.tag("framework")).isEqualTo("micronaut");
              assertThat(event.tag("integration")).isEqualTo("framework-log");
              assertThat(event.tag("logger")).isEqualTo(logger);
            });
  }
}

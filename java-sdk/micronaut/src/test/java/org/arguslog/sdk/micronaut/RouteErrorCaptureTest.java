package org.arguslog.sdk.micronaut;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.arguslog.sdk.micronaut.testsupport.EventSink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

class RouteErrorCaptureTest {

  private static final List<String> FAILING_ROUTES =
      List.of(
          "blocking",
          "checked",
          "error",
          "execute-on",
          "mono",
          "flux",
          "completion-stage",
          "serialization",
          "request-filter",
          "response-filter",
          "lazy-bean",
          "listener");

  private final EventSink sink = new EventSink();

  @AfterEach
  void stopSink() {
    sink.close();
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "blocking, blocking",
    "checked, checked",
    "error, java-error",
    "execute-on, execute-on",
    "mono, mono",
    "flux, flux",
    "completion-stage, completion-stage",
    "serialization, serialization",
    "request-filter, request-filter",
    "response-filter, response-filter",
    "lazy-bean, lazy-bean",
    "listener, listener"
  })
  void reportsUnhandledRouteErrorOnce(String route, String failure) {
    try (TestApp app = TestApp.reportingTo(sink, "routes")) {
      assertThat(app.get("/routes/" + route).status()).isEqualTo(500);
      sink.awaitAny();
    }

    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.stack()).contains(failure);
              assertThat(event.level()).isEqualTo("error");
              assertThat(event.tag("framework")).isEqualTo("micronaut");
              assertThat(event.tag("integration")).isEqualTo("http-server");
              assertThat(event.tag("http.method")).isEqualTo("GET");
              assertThat(event.tag("http.route")).isEqualTo("/routes/" + route);
            });
  }

  @Test
  void ignoresHandledErrors() {
    try (TestApp app = TestApp.reportingTo(sink, "routes")) {
      requestHandledErrors(app);
    }

    assertThat(sink.settledEvents()).isEmpty();
  }

  @Test
  void ignoresHandledErrorsWhenLoggingThem() {
    ListAppender<ILoggingEvent> logged = new ListAppender<>();
    Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    try (TestApp app =
        TestApp.start(
            "routes",
            Map.of("arguslog.dsn", sink.dsn(), "micronaut.server.log-handled-exceptions", true))) {
      logged.start();
      root.addAppender(logged);
      requestHandledErrors(app);
    } finally {
      root.detachAppender(logged);
    }

    assertThat(logged.list).anyMatch(event -> event.getThrowableProxy() != null);
    assertThat(sink.settledEvents()).isEmpty();
  }

  @Test
  void keepsResponseUnchanged() {
    List<TestApp.Reply> withoutSdk = replies(Map.of("arguslog.enabled", false));

    List<TestApp.Reply> withSdk = replies(Map.of("arguslog.dsn", sink.dsn()));

    assertThat(withSdk).isEqualTo(withoutSdk);
    assertThat(sink.settledEvents()).hasSize(FAILING_ROUTES.size());
  }

  @Test
  void keepsTheApplicationsOwnErrorResponseProcessor() {
    TestApp.Reply reply;
    try (TestApp app =
        TestApp.start(
            "routes", Map.of("arguslog.dsn", sink.dsn(), "test.error-processor", "application"))) {
      reply = app.get("/routes/blocking");
      sink.awaitAny();
    }

    assertThat(reply).isEqualTo(new TestApp.Reply(500, "the application's own error body"));
    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(event -> assertThat(event.tag("integration")).isEqualTo("http-server"));
  }

  @Test
  void keepsAHandlerThatInjectsTheProcessorByItsClass() {
    List<TestApp.Reply> withoutSdk =
        processorReplies(Map.of("arguslog.enabled", false, "arguslog.dsn", sink.dsn()));

    List<TestApp.Reply> withSdk = processorReplies(Map.of("arguslog.dsn", sink.dsn()));

    assertThat(withSdk)
        .isEqualTo(withoutSdk)
        .containsExactly(
            new TestApp.Reply(400, "the application's own error body"),
            new TestApp.Reply(500, "the application's own error body"));
    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(event -> assertThat(event.tag("http.route")).isEqualTo("/routes/blocking"));
  }

  @Test
  void keepsResponseUnchangedWithTheApplicationsOwnProcessor() {
    Map<String, Object> ownProcessor = Map.of("test.error-processor", "application");

    List<TestApp.Reply> withoutSdk = replies(with(ownProcessor, "arguslog.enabled", false));
    List<TestApp.Reply> withSdk = replies(with(ownProcessor, "arguslog.dsn", sink.dsn()));

    assertThat(withSdk).isEqualTo(withoutSdk);
    assertThat(sink.settledEvents()).hasSize(FAILING_ROUTES.size());
  }

  @Test
  void tagsRouteTemplateNotUrl() {
    try (TestApp app = TestApp.reportingTo(sink, "routes")) {
      app.get("/routes/users/jane-private-4711?token=private-query");
      sink.awaitAny();
    }

    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.tag("http.route")).isEqualTo("/routes/users/{id}");
              assertThat(event.body())
                  .doesNotContain("jane-private-4711")
                  .doesNotContain("private-query");
            });
  }

  @Test
  void tagsFrameworkLoggedErrorWithTheRouteBeingServed() {
    try (TestApp app = TestApp.reportingTo(sink, "routes")) {
      assertThat(app.get("/routes/logged-by-framework").status()).isEqualTo(200);
      sink.awaitAny();
    }

    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.tag("integration")).isEqualTo("framework-log");
              assertThat(event.tag("http.method")).isEqualTo("GET");
              assertThat(event.tag("http.route")).isEqualTo("/routes/logged-by-framework");
            });
  }

  @ParameterizedTest
  @ValueSource(strings = {"/stream/json", "/stream/file"})
  void ignoresClientDisconnect(String path) throws Exception {
    try (TestApp app = TestApp.reportingTo(sink, "streams")) {
      abortAfterFirstBytes(app, path);

      assertThat(app.bean(StreamTestBeans.Abandoned.class).latch.await(20, TimeUnit.SECONDS))
          .as("the server noticed the disconnect")
          .isTrue();
    }

    assertThat(sink.settledEvents()).isEmpty();
  }

  private static void abortAfterFirstBytes(TestApp app, String path) throws IOException {
    try (Socket socket = new Socket("127.0.0.1", app.port())) {
      socket.setSoTimeout(20_000);
      socket.setSoLinger(true, 0);
      socket
          .getOutputStream()
          .write(
              ("GET " + path + " HTTP/1.1\r\nHost: localhost\r\n\r\n")
                  .getBytes(StandardCharsets.US_ASCII));
      assertThat(socket.getInputStream().readNBytes(100)).hasSize(100);
    }
  }

  private List<TestApp.Reply> replies(Map<String, Object> configuration) {
    try (TestApp app = TestApp.start("routes", configuration)) {
      return FAILING_ROUTES.stream().map(route -> app.get("/routes/" + route)).toList();
    }
  }

  private List<TestApp.Reply> processorReplies(Map<String, Object> configuration) {
    try (TestApp app =
        TestApp.start("routes", with(configuration, "test.error-processor", "application"))) {
      return List.of(app.get("/handled/with-processor"), app.get("/routes/blocking"));
    }
  }

  private static Map<String, Object> with(
      Map<String, Object> configuration, String key, Object value) {
    Map<String, Object> extended = new HashMap<>(configuration);
    extended.put(key, value);
    return extended;
  }

  private static void requestHandledErrors(TestApp app) {
    assertThat(app.get("/handled/not-found").status()).isEqualTo(404);
    assertThat(app.get("/handled/unavailable").status()).isEqualTo(503);
    assertThat(app.get("/handled/conflict").status()).isEqualTo(409);
    assertThat(app.get("/handled/server-error").status()).isEqualTo(500);
    assertThat(app.get("/handled/local").status()).isEqualTo(400);
    assertThat(app.get("/handled/query").status()).isEqualTo(400);
    assertThat(app.postJson("/handled/body", "{bad").status()).isEqualTo(400);
    assertThat(app.get("/no-such-route").status()).isEqualTo(404);
  }
}

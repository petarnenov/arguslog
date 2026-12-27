package org.arguslog.sdk.micronaut;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.env.MapPropertySource;
import io.micronaut.context.env.PropertySource;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.ArguslogOptions;
import org.arguslog.sdk.micronaut.testsupport.EventSink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

class ConfigurationTest {

  private static final String NOT_STARTED_WARNING =
      "Arguslog did not start, check the arguslog.* configuration"
          + " (java.lang.IllegalArgumentException)";

  private final EventSink sink = new EventSink();
  private final ListAppender<ILoggingEvent> logged = new ListAppender<>();
  private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);

  @BeforeEach
  void forgetEarlierClient() {
    Arguslog.close();
    logged.start();
    root.addAppender(logged);
  }

  @AfterEach
  void stopSink() {
    root.detachAppender(logged);
    sink.close();
  }

  @ParameterizedTest
  @CsvSource({
    "arguslog.dsn, https://fake-secret-key@127.0.0.1/1",
    "arguslog.sample-rate, 2",
    "arguslog.max-queue-size, 0",
    "arguslog.extra-scrub-patterns, [fake-secret-key"
  })
  void invalidDsnDoesNotStopApplicationOrLogKey(String key, String invalid) {
    Map<String, Object> configuration =
        new HashMap<>(Map.of("arguslog.dsn", "arguslog://fake-secret-key@127.0.0.1:9/api/1"));
    configuration.put(key, invalid);

    try (TestApp app = TestApp.start("routes", configuration)) {
      assertThat(app.get("/routes/blocking").status()).isEqualTo(500);
    }

    assertThat(Arguslog.getClient()).isNull();
    assertThat(logged.list)
        .filteredOn(
            event -> event.getLoggerName().equals(ArguslogContextConfigurer.class.getName()))
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.getLevel().toString()).isEqualTo("WARN");
              assertThat(event.getFormattedMessage()).contains("Exception");
              assertThat(event.getThrowableProxy()).isNull();
            });
    assertThat(logged.list).noneMatch(event -> rendered(event).contains("fake-secret-key"));
  }

  @ParameterizedTest(name = "{0}={1}")
  @MethodSource("unconvertibleValues")
  void unconvertibleValueLeavesTheSdkOff(String key, Object invalid) {
    Map<String, Object> configuration = Map.of("arguslog.dsn", sink.dsn(), key, invalid);

    try (TestApp app = TestApp.start("routes", configuration)) {
      assertThat(app.get("/routes/blocking").status()).isEqualTo(500);
      assertThatThrownBy(() -> new ArguslogSettings(app.context()).options())
          .isExactlyInstanceOf(IllegalArgumentException.class)
          .hasMessage("Invalid value for " + key)
          .hasNoCause();
    }

    assertThat(Arguslog.getClient()).isNull();
    assertThat(sink.events()).isEmpty();
    assertThat(logged.list)
        .filteredOn(event -> event.getLoggerName().startsWith("org.arguslog"))
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.getFormattedMessage()).isEqualTo(NOT_STARTED_WARNING);
              assertThat(event.getThrowableProxy()).isNull();
            });
  }

  static Stream<Arguments> unconvertibleValues() {
    return Stream.of(
        arguments("arguslog.sample-rate", "10%"),
        arguments("arguslog.sample-rate", "abc"),
        arguments("arguslog.max-queue-size", "1k"),
        arguments("arguslog.flush-timeout", "2sec"),
        arguments("arguslog.flush-timeout", "5"),
        arguments("arguslog.flush-timeout", 5),
        arguments("arguslog.scrubbing", "enabled"),
        arguments("arguslog.scrubbing", "1"),
        arguments("arguslog.scrubbing", 0),
        arguments("arguslog.debug", "maybe"),
        arguments("arguslog.enabled", "maybe"),
        arguments("arguslog.enabled", "0"));
  }

  @ParameterizedTest
  @CsvSource({
    "arguslog.sample-rate, unconvertible-4711",
    "arguslog.max-queue-size, unconvertible-4711",
    "arguslog.flush-timeout, unconvertible-4711",
    "arguslog.scrubbing, unconvertible-4711",
    "arguslog.debug, unconvertible-4711",
    "arguslog.enabled, unconvertible-4711"
  })
  void unconvertibleValueIsNeverLogged(String key, String invalid) {
    try (ApplicationContext context =
        ApplicationContext.run(Map.of("arguslog.dsn", sink.dsn(), key, invalid))) {
      assertThat(context.isRunning()).isTrue();
    }

    assertThat(Arguslog.getClient()).isNull();
    assertThat(logged.list).noneMatch(event -> rendered(event).contains(invalid));
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "TRUE", "yes", "y", "on", " On "})
  void readsWordsForTrue(String word) {
    try (ApplicationContext context =
        ApplicationContext.run(
            Map.of(
                "arguslog.dsn", sink.dsn(),
                "arguslog.enabled", word,
                "arguslog.scrubbing", word,
                "arguslog.debug", word))) {
      ArguslogOptions options = new ArguslogSettings(context).options().orElseThrow();

      assertThat(options.scrubbingEnabled()).isTrue();
      assertThat(options.debug()).isTrue();
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "FALSE", "no", "n", "off", " Off "})
  void readsWordsForFalse(String word) {
    try (ApplicationContext context =
        ApplicationContext.run(
            Map.of(
                "arguslog.dsn", sink.dsn(),
                "arguslog.scrubbing", word,
                "arguslog.debug", word))) {
      ArguslogOptions options = new ArguslogSettings(context).options().orElseThrow();

      assertThat(options.scrubbingEnabled()).isFalse();
      assertThat(options.debug()).isFalse();
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "FALSE", "no", "n", "off", " Off "})
  void wordsForFalseSwitchTheSdkOff(String word) {
    try (ApplicationContext context =
        ApplicationContext.run(Map.of("arguslog.dsn", sink.dsn(), "arguslog.enabled", word))) {
      assertThat(new ArguslogSettings(context).options()).isEmpty();
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   "})
  void blankValuesKeepTheDefaults(String blank) {
    Map<String, Object> configuration = new HashMap<>(Map.of("arguslog.dsn", sink.dsn()));
    Stream.of(
            "enabled",
            "environment",
            "release",
            "sample-rate",
            "max-queue-size",
            "flush-timeout",
            "scrubbing",
            "extra-scrub-patterns",
            "debug")
        .forEach(name -> configuration.put("arguslog." + name, blank));

    try (ApplicationContext context = ApplicationContext.run(configuration)) {
      ArguslogOptions options = new ArguslogSettings(context).options().orElseThrow();

      assertThat(options)
          .usingRecursiveComparison()
          .isEqualTo(ArguslogOptions.builder().dsn(sink.dsn()).build());
    }
  }

  @Test
  void ignoresBlankExtraScrubPatterns() {
    Map<String, Object> configuration =
        Map.of(
            "arguslog.dsn", sink.dsn(),
            "arguslog.extra-scrub-patterns", List.of("", "order-[0-9]+", "   "));

    try (ApplicationContext context = ApplicationContext.run(configuration)) {
      ArguslogOptions options = new ArguslogSettings(context).options().orElseThrow();

      assertThat(options.extraScrubPatterns())
          .extracting(Pattern::pattern)
          .containsExactly("order-[0-9]+");
    }
  }

  @Test
  void unboundedLookingQueueSizeDoesNotStopStartup() {
    Map<String, Object> configuration =
        Map.of("arguslog.dsn", sink.dsn(), "arguslog.max-queue-size", "2147483647");

    try (TestApp app = TestApp.start("routes", configuration)) {
      assertThat(app.get("/routes/blocking").status()).isEqualTo(500);
      sink.awaitAny();
    }

    assertThat(Arguslog.getClient()).isNotNull();
    assertThat(sink.settledEvents()).hasSize(1);
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "none",
      value = {"none", "''", "'   '"})
  void missingDsnIsNoOp(String dsn) {
    Map<String, Object> configuration = dsn == null ? Map.of() : Map.of("arguslog.dsn", dsn);

    try (TestApp app = TestApp.start("routes", configuration)) {
      assertThat(app.get("/routes/blocking").status()).isEqualTo(500);
    }

    assertThat(Arguslog.getClient()).isNull();
    assertThat(logged.list).noneMatch(event -> event.getLoggerName().startsWith("org.arguslog"));
  }

  @Test
  void disabledIsNoOp() {
    try (TestApp app =
        TestApp.start("routes", Map.of("arguslog.enabled", false, "arguslog.dsn", sink.dsn()))) {
      assertThat(app.get("/routes/blocking").status()).isEqualTo(500);
    }

    assertThat(Arguslog.getClient()).isNull();
    assertThat(sink.events()).isEmpty();
  }

  @Test
  void mapsEveryKey() {
    Map<String, Object> configuration =
        Map.of(
            "arguslog.dsn", sink.dsn(),
            "arguslog.environment", "staging",
            "arguslog.release", "1.2.3",
            "arguslog.sample-rate", "0.25",
            "arguslog.max-queue-size", "7",
            "arguslog.flush-timeout", "1500ms",
            "arguslog.scrubbing", "false",
            "arguslog.extra-scrub-patterns", List.of("order-\\d{3,5}", "ticket-[0-9]+"),
            "arguslog.debug", "true");

    try (ApplicationContext context = ApplicationContext.run(configuration)) {
      ArguslogOptions options = new ArguslogSettings(context).options().orElseThrow();

      assertThat(options.dsn()).isEqualTo(sink.dsn());
      assertThat(options.environment()).isEqualTo("staging");
      assertThat(options.release()).isEqualTo("1.2.3");
      assertThat(options.sampleRate()).isEqualTo(0.25);
      assertThat(options.maxQueueSize()).isEqualTo(7);
      assertThat(options.flushTimeout()).isEqualTo(Duration.ofMillis(1500));
      assertThat(options.scrubbingEnabled()).isFalse();
      assertThat(options.extraScrubPatterns())
          .extracting(Pattern::pattern)
          .containsExactly("order-\\d{3,5}", "ticket-[0-9]+");
      assertThat(options.debug()).isTrue();
    }
  }

  @Test
  void readsEnvironmentVariables() {
    Map<String, Object> variables =
        Map.of(
            "ARGUSLOG_DSN", sink.dsn(),
            "ARGUSLOG_SAMPLE_RATE", "0.5",
            "ARGUSLOG_MAX_QUEUE_SIZE", "9",
            "ARGUSLOG_FLUSH_TIMEOUT", "3s");
    PropertySource environment =
        new MapPropertySource("test-environment", variables) {
          @Override
          public PropertyConvention getConvention() {
            return PropertyConvention.ENVIRONMENT_VARIABLE;
          }
        };

    try (ApplicationContext context =
        ApplicationContext.builder().propertySources(environment).start()) {
      ArguslogOptions options = new ArguslogSettings(context).options().orElseThrow();

      assertThat(options.dsn()).isEqualTo(sink.dsn());
      assertThat(options.sampleRate()).isEqualTo(0.5);
      assertThat(options.maxQueueSize()).isEqualTo(9);
      assertThat(options.flushTimeout()).isEqualTo(Duration.ofSeconds(3));
    }
  }

  @Test
  void configuredValuesReachTheEvent() {
    try (ApplicationContext context =
        ApplicationContext.run(
            Map.of(
                "arguslog.dsn", sink.dsn(),
                "arguslog.environment", "staging",
                "arguslog.release", "1.2.3",
                "arguslog.extra-scrub-patterns", "order-[0-9]+"))) {
      assertThat(context.isRunning()).isTrue();
      Arguslog.captureException(new TestFailure("failed order-4711"));
    }

    assertThat(sink.settledEvents())
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.field("environment")).isEqualTo("staging");
              assertThat(event.field("release")).isEqualTo("1.2.3");
              assertThat(event.body()).doesNotContain("order-4711");
            });
  }

  private static String rendered(ILoggingEvent event) {
    String throwable =
        event.getThrowableProxy() == null
            ? ""
            : ThrowableProxyUtil.asString(event.getThrowableProxy());
    return event.getFormattedMessage() + throwable;
  }
}

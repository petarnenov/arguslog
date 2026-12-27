package org.arguslog.sdk.logback;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.spi.LoggingEventVO;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.ArguslogOptions;
import org.arguslog.sdk.testsupport.EventSink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ArguslogLogbackAppenderTest {

  private final LoggerContext loggerContext = new LoggerContext();
  private final ArguslogLogbackAppender appender = new ArguslogLogbackAppender();
  private final Logger logger = loggerContext.getLogger("test");
  private EventSink sink;

  @BeforeEach
  void setUp() {
    loggerContext.setMDCAdapter(new LogbackMDCAdapter());
    sink = EventSink.accepting();
    Arguslog.init(ArguslogOptions.builder().dsn(sink.dsn()).build());
    appender.setContext(loggerContext);
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void tearDown() {
    loggerContext.stop();
    Arguslog.close();
    sink.close();
  }

  @Test
  void sendsOriginalThrowableType() {
    logger.error("failed", new IllegalStateException("boom"));

    JsonNode event = sink.awaitEvents(1).get(0);
    assertThat(event.path("level").asText()).isEqualTo("error");
    assertThat(event.at("/exception/values/0/type").asText())
        .isEqualTo("java.lang.IllegalStateException");
    assertThat(event.at("/exception/values/0/value").asText()).isEqualTo("boom");
  }

  @Test
  void doesNotRepeatCapturedError() {
    Throwable captured = new IllegalStateException("captured by the application");
    Throwable logged = new IllegalArgumentException("logged twice");

    Arguslog.captureException(captured);
    logger.error("failed", captured);
    logger.error("failed", logged);
    logger.error("failed again", new RuntimeException(logged));
    logger.error("sentinel");

    assertThat(delivered())
        .containsExactly(
            "java.lang.IllegalStateException", "java.lang.IllegalArgumentException", "sentinel");
  }

  @Test
  void sendsTheRenderedStackWhenThereIsNoLiveThrowable() {
    LoggingEvent live =
        new LoggingEvent(
            getClass().getName(),
            logger,
            Level.ERROR,
            "failed",
            new IllegalStateException("boom"),
            null);

    appender.doAppend(LoggingEventVO.build(live));

    JsonNode exception = sink.awaitEvents(1).get(0).at("/exception/values/0");
    assertThat(exception.path("value").asText()).isEqualTo("boom");
    assertThat(exception.at("/stacktrace/raw").asText())
        .contains("java.lang.IllegalStateException: boom");
  }

  private List<String> delivered() {
    Arguslog.getClient().flush();
    return sink.events().stream()
        .map(
            event ->
                event.has("message")
                    ? event.path("message").asText()
                    : event.at("/exception/values/0/type").asText())
        .toList();
  }
}

package org.arguslog.sdk.micronaut;

import static java.util.Map.entry;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggerContextListener;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.UnsynchronizedAppenderBase;
import java.util.Map;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.ArguslogContext;
import org.slf4j.LoggerFactory;

/** Reports the throwables that Micronaut, Reactor and Netty log because nothing handled them. */
final class FrameworkErrorAppender extends UnsynchronizedAppenderBase<ILoggingEvent> {

  /** Loggers through which the frameworks give up on an error, with the level they do it at. */
  private static final Map<String, Level> LAST_RESORT_LOGGERS =
      Map.ofEntries(
          entry("io.micronaut.http.server.netty.RoutingInBoundHandler", Level.ERROR),
          entry("io.micronaut.http.server.netty.handler.PipeliningServerHandler", Level.WARN),
          entry("io.micronaut.http.server.netty.handler.Http2ServerHandler", Level.WARN),
          entry(
              "io.micronaut.http.server.netty.websocket.NettyServerWebSocketHandler", Level.ERROR),
          entry("io.micronaut.scheduling.DefaultTaskExceptionHandler", Level.ERROR),
          entry("io.micronaut.scheduling.TaskExecutors", Level.ERROR),
          entry("io.micronaut.runtime.Micronaut", Level.ERROR),
          entry("io.netty.util.concurrent.AbstractEventExecutor", Level.WARN),
          entry("io.micronaut.context.DefaultBeanContext", Level.WARN),
          entry("reactor.core.publisher.Operators", Level.ERROR));

  static boolean canAttach() {
    return LoggerFactory.getILoggerFactory() instanceof LoggerContext;
  }

  static void attach() {
    LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
    FrameworkErrorAppender appender = new FrameworkErrorAppender();
    appender.setContext(context);
    appender.setName("ARGUSLOG_UNHANDLED");
    appender.attachTo(context);
    context.addListener(new ReattachOnReset(appender));
  }

  private void attachTo(LoggerContext context) {
    start();
    LAST_RESORT_LOGGERS.keySet().forEach(name -> context.getLogger(name).addAppender(this));
  }

  @Override
  protected void append(ILoggingEvent event) {
    // Null for a child of a listed logger, whose events reach this appender by additivity.
    Level lastResortLevel = LAST_RESORT_LOGGERS.get(event.getLoggerName());
    if (lastResortLevel != null
        && event.getLevel().isGreaterOrEqual(lastResortLevel)
        && event.getThrowableProxy() instanceof ThrowableProxy proxy) {
      Arguslog.captureUnhandled(proxy.getThrowable(), context(event.getLoggerName()));
    }
  }

  private static ArguslogContext context(String loggerName) {
    return CaptureTags.of("framework-log")
        .with("logger", loggerName)
        .withCurrentRequest()
        .at(org.arguslog.sdk.Level.ERROR);
  }

  /** Micronaut resets Logback at startup and on refresh when any logger.* key is configured. */
  private record ReattachOnReset(FrameworkErrorAppender appender) implements LoggerContextListener {

    @Override
    public boolean isResetResistant() {
      return true;
    }

    @Override
    public void onReset(LoggerContext context) {
      appender.attachTo(context);
    }

    @Override
    public void onStart(LoggerContext context) {}

    @Override
    public void onStop(LoggerContext context) {}

    @Override
    public void onLevelChange(Logger logger, Level level) {}
  }
}

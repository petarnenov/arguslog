package org.arguslog.sdk.micronaut;

import io.micronaut.core.reflect.ClassUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Installs the process-wide hooks once, however many application contexts start. */
final class UnhandledErrorHooks {

  private static final Logger LOG = LoggerFactory.getLogger(UnhandledErrorHooks.class);

  // A flag, because the application may replace the default handler after the first installation.
  private static boolean installed;

  private UnhandledErrorHooks() {}

  static synchronized void install() {
    if (installed) {
      return;
    }
    installed = true;
    Thread.setDefaultUncaughtExceptionHandler(
        new UncaughtErrorReporter(Thread.getDefaultUncaughtExceptionHandler()));
    Runtime.getRuntime()
        .addShutdownHook(new Thread(DeliveryOnStop::deliverQueued, "arguslog-shutdown"));
    if (logbackIsTheBackend()) {
      FrameworkErrorAppender.attach();
    } else {
      LOG.warn("Arguslog does not see framework-logged errors: Logback is not the logging backend");
    }
  }

  private static boolean logbackIsTheBackend() {
    return ClassUtils.isPresent(
            "ch.qos.logback.classic.LoggerContext", UnhandledErrorHooks.class.getClassLoader())
        && FrameworkErrorAppender.canAttach();
  }
}

package org.arguslog.sdk.micronaut;

import ch.qos.logback.classic.Logger;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.reflect.ClassUtils;
import java.util.Map;
import org.arguslog.sdk.Arguslog;
import org.slf4j.LoggerFactory;

/** Main class of a forked JVM: arguments are the scenario and the DSN. */
public final class HookProbe {

  private static final String TASK_LOGGER = "io.micronaut.scheduling.DefaultTaskExceptionHandler";

  private HookProbe() {}

  public static void main(String[] arguments) throws Exception {
    String scenario = arguments[0];
    Map<String, Object> configuration = Map.of("arguslog.dsn", arguments[1]);
    switch (scenario) {
      case "previous-handler" -> {
        Thread.setDefaultUncaughtExceptionHandler(
            (thread, error) -> System.out.println("PREVIOUS-HANDLER saw " + thread.getName()));
        ApplicationContext.run(configuration);
        failThread();
      }
      case "uncaught" -> {
        ApplicationContext.run(configuration);
        failThread();
      }
      case "replaced-handler" -> replacedHandler(configuration);
      case "queued-at-exit" -> {
        ApplicationContext.run(configuration);
        for (int index = 0; index < 5; index++) {
          Arguslog.captureException(new TestFailure("queued-" + index));
        }
      }
      case "no-http-server" -> {
        ApplicationContext context = ApplicationContext.run(configuration);
        System.out.println("STARTED " + context.isRunning());
        printPresence("io.micronaut.http.server.HttpServerConfiguration");
        failThread();
      }
      case "no-logback" -> {
        try (TestApp app = TestApp.start("routes", configuration)) {
          System.out.println("STATUS " + app.get("/routes/blocking").status());
          printPresence("ch.qos.logback.classic.LoggerContext");
          failThread();
        }
      }
      default -> throw new IllegalArgumentException(scenario);
    }
  }

  private static void replacedHandler(Map<String, Object> configuration) throws Exception {
    ApplicationContext.run(configuration);
    Thread.UncaughtExceptionHandler applications = (thread, error) -> {};
    Thread.setDefaultUncaughtExceptionHandler(applications);
    ApplicationContext.run(configuration);
    System.out.println(
        "APPLICATION-HANDLER-KEPT "
            + (Thread.getDefaultUncaughtExceptionHandler() == applications));
    Logger logger = (Logger) LoggerFactory.getLogger(TASK_LOGGER);
    int appenders = 0;
    for (var attached = logger.iteratorForAppenders(); attached.hasNext(); attached.next()) {
      appenders++;
    }
    System.out.println("ARGUSLOG-APPENDERS " + appenders);
    logger.error("given up", new TestFailure("framework"));
  }

  private static void printPresence(String type) {
    System.out.println("PRESENT " + ClassUtils.isPresent(type, HookProbe.class.getClassLoader()));
  }

  private static void failThread() throws InterruptedException {
    Thread.ofPlatform()
        .name("probe-thread")
        .start(
            () -> {
              throw new TestFailure("uncaught-in-probe");
            })
        .join();
  }
}

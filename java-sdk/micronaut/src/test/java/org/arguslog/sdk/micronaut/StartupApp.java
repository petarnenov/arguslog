package org.arguslog.sdk.micronaut;

import io.micronaut.context.annotation.Context;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.runtime.Micronaut;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.runtime.server.event.ServerStartupEvent;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;

/** Main class of a forked JVM, started the way an application starts. */
public final class StartupApp {

  private StartupApp() {}

  public static void main(String[] arguments) {
    Micronaut.run(StartupApp.class, arguments);
    System.out.println("STARTED");
  }

  @Context
  @Requires(property = "test.fail", value = "context")
  static class FailingContextBean {
    @PostConstruct
    void init() {
      throw new TestFailure("context");
    }
  }

  @Singleton
  @Requires(property = "test.fail", value = "startup-event")
  static class FailingStartupListener {
    @EventListener
    void on(StartupEvent event) {
      throw new TestFailure("startup-event");
    }
  }

  @Singleton
  @Requires(property = "test.fail", value = "server-startup")
  static class FailingServerStartupListener {
    @EventListener
    void on(ServerStartupEvent event) {
      throw new TestFailure("server-startup");
    }
  }

  @Context
  @Requires(property = "test.fail", value = "pre-destroy")
  static class FailingDestroyBean {
    @PreDestroy
    void destroy() {
      throw new TestFailure("pre-destroy");
    }
  }
}

package org.arguslog.operations.selfmonitoring;

import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.StartupEvent;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.ArguslogOptions;

/** Reports the service's own errors to Arguslog. A blank DSN leaves the SDK untouched. */
@Singleton
class SelfMonitoring implements ApplicationEventListener<StartupEvent> {

  private final ArguslogSettings settings;

  SelfMonitoring(ArguslogSettings settings) {
    this.settings = settings;
  }

  @Override
  public void onApplicationEvent(StartupEvent event) {
    String dsn = settings.dsn();
    if (!settings.enabled() || dsn == null || dsn.isBlank()) {
      return;
    }
    Arguslog.init(options(dsn));
  }

  @PreDestroy
  void stop() {
    Arguslog.close();
  }

  private ArguslogOptions options(String dsn) {
    return ArguslogOptions.builder()
        .dsn(dsn)
        .environment(settings.environment())
        .release(settings.release())
        .sampleRate(settings.sampleRate())
        .maxQueueSize(settings.maxQueueSize())
        .scrubbingEnabled(settings.scrubbing())
        .debug(settings.debug())
        .build();
  }
}

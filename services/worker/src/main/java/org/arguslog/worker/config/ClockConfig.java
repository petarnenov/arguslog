package org.arguslog.worker.config;

import io.micronaut.context.annotation.Factory;
import jakarta.inject.Singleton;
import java.time.Clock;

@Factory
public class ClockConfig {

  @Singleton
  public Clock systemClock() {
    return Clock.systemUTC();
  }
}

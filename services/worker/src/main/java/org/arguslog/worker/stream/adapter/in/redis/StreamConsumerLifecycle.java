package org.arguslog.worker.stream.adapter.in.redis;

import io.micronaut.context.event.ShutdownEvent;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.runtime.event.annotation.EventListener;
import jakarta.inject.Singleton;
import java.time.Duration;
import java.util.List;

/** Starts the stream consumers with the application and stops them before their dependencies. */
@Singleton
public class StreamConsumerLifecycle {

  /** Shared by all consumers and well inside the 30 s Kubernetes grants a terminating pod. */
  private static final Duration STOP_TIMEOUT = Duration.ofSeconds(15);

  private final List<RedisStreamConsumer> consumers;

  public StreamConsumerLifecycle(List<RedisStreamConsumer> consumers) {
    this.consumers = consumers;
  }

  @EventListener
  public void start(StartupEvent event) {
    consumers.forEach(RedisStreamConsumer::start);
  }

  @EventListener
  public void stop(ShutdownEvent event) {
    consumers.forEach(RedisStreamConsumer::requestStop);
    long deadline = System.nanoTime() + STOP_TIMEOUT.toNanos();
    for (RedisStreamConsumer consumer : consumers) {
      consumer.awaitStop(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
    }
  }
}

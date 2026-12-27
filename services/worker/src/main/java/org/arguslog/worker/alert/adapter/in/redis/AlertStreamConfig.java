package org.arguslog.worker.alert.adapter.in.redis;

import io.lettuce.core.RedisClient;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;
import org.arguslog.worker.alert.application.EvaluatePersistedEventUseCase;
import org.arguslog.worker.stream.adapter.in.redis.RedisStreamConsumer;
import org.arguslog.worker.stream.adapter.in.redis.StreamReclaimProperties;
import org.arguslog.worker.stream.adapter.in.redis.StreamSubscription;
import tools.jackson.databind.ObjectMapper;

/** Consumes persisted events on a group of its own, so slow dispatch cannot stall persistence. */
@Factory
@Requires(property = "arguslog.worker.alerts.stream-enabled", notEquals = "false")
public class AlertStreamConfig {

  @Singleton
  public PersistedEventListener persistedEventListener(
      EvaluatePersistedEventUseCase useCase, ObjectMapper mapper) {
    return new PersistedEventListener(useCase, mapper);
  }

  @Singleton
  public RedisStreamConsumer alertStreamConsumer(
      RedisClient client,
      AlertStreamProperties props,
      StreamReclaimProperties reclaim,
      PersistedEventListener listener) {
    return new RedisStreamConsumer(
        client,
        new StreamSubscription(
            props.streamKey(),
            props.consumerGroup(),
            props.consumerName(),
            props.batchSize(),
            props.pollTimeout()),
        listener,
        reclaim);
  }
}

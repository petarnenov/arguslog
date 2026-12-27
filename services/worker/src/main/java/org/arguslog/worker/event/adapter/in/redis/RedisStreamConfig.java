package org.arguslog.worker.event.adapter.in.redis;

import io.lettuce.core.RedisClient;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;
import org.arguslog.worker.event.application.ProcessEventUseCase;
import org.arguslog.worker.stream.adapter.in.redis.RedisStreamConsumer;
import org.arguslog.worker.stream.adapter.in.redis.StreamReclaimProperties;
import org.arguslog.worker.stream.adapter.in.redis.StreamSubscription;

/** Consumes the incoming events that ingest publishes. */
@Factory
@Requires(property = "arguslog.worker.stream-enabled", notEquals = "false")
public class RedisStreamConfig {

  @Singleton
  public RedisStreamEventListener redisStreamEventListener(ProcessEventUseCase useCase) {
    return new RedisStreamEventListener(useCase);
  }

  @Singleton
  public RedisStreamConsumer eventStreamConsumer(
      RedisClient client,
      RedisStreamProperties props,
      StreamReclaimProperties reclaim,
      RedisStreamEventListener listener) {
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

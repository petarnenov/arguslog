package org.arguslog.worker.event.adapter.in.redis;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

@ConfigurationProperties("arguslog.worker")
public record RedisStreamProperties(
    @Nullable String streamKey,
    @Nullable String consumerGroup,
    @Nullable String consumerName,
    @Bindable(defaultValue = "50") int batchSize,
    @Nullable Duration pollTimeout) {

  public RedisStreamProperties {
    if (streamKey == null || streamKey.isBlank()) streamKey = "events:incoming";
    if (consumerGroup == null || consumerGroup.isBlank()) consumerGroup = "worker";
    if (consumerName == null || consumerName.isBlank()) consumerName = "worker-1";
    if (batchSize <= 0) batchSize = 50;
    if (pollTimeout == null || pollTimeout.isZero() || pollTimeout.isNegative()) {
      pollTimeout = Duration.ofMillis(1000);
    }
  }
}

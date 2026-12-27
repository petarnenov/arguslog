package org.arguslog.worker.alert.adapter.in.redis;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;
import java.time.Duration;
import org.arguslog.worker.event.adapter.in.redis.RedisStreamProperties;
import org.jspecify.annotations.Nullable;

/**
 * Properties for the alerts pipeline's listener — separate stream + consumer group from the ingest
 * one ({@link RedisStreamProperties}) so a slow dispatch (Telegram down, etc.) cannot stall event
 * persistence.
 */
@ConfigurationProperties("arguslog.worker.alerts")
public record AlertStreamProperties(
    @Nullable String streamKey,
    @Nullable String consumerGroup,
    @Nullable String consumerName,
    @Bindable(defaultValue = "25") int batchSize,
    @Nullable Duration pollTimeout) {

  public AlertStreamProperties {
    if (streamKey == null || streamKey.isBlank()) streamKey = "events:persisted";
    if (consumerGroup == null || consumerGroup.isBlank()) consumerGroup = "worker-alerts";
    if (consumerName == null || consumerName.isBlank()) consumerName = "worker-alerts-1";
    if (batchSize <= 0) batchSize = 25;
    if (pollTimeout == null || pollTimeout.isZero() || pollTimeout.isNegative()) {
      pollTimeout = Duration.ofMillis(1000);
    }
  }
}

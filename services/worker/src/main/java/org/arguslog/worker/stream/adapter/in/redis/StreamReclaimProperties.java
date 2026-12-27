package org.arguslog.worker.stream.adapter.in.redis;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;
import java.time.Duration;

/**
 * When an unacknowledged entry is taken over.
 *
 * @param minIdle must stay above the longest time a live worker needs for one read batch, because
 *     the entries of a batch age while the ones before them are handled. A full alert batch of 25
 *     entries that each wait for the slowest destination timeout (10 s) takes 250 s.
 */
@ConfigurationProperties("arguslog.worker.reclaim")
public record StreamReclaimProperties(
    @Bindable(defaultValue = "5m") Duration minIdle,
    @Bindable(defaultValue = "30s") Duration interval,
    @Bindable(defaultValue = "100") int pageSize) {

  public StreamReclaimProperties {
    if (minIdle == null || minIdle.isNegative()) minIdle = Duration.ofMinutes(5);
    if (interval == null || interval.isNegative()) interval = Duration.ofSeconds(30);
    if (pageSize <= 0) pageSize = 100;
  }
}

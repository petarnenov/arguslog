package org.arguslog.worker.stream.adapter.in.redis;

import java.time.Duration;

/** Which stream one consumer reads, as whom, and how much at a time. */
public record StreamSubscription(
    String streamKey, String group, String consumerName, int batchSize, Duration blockTime) {}

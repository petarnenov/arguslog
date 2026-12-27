package org.arguslog.worker.stream.adapter.in.redis;

import io.lettuce.core.StreamMessage;
import io.lettuce.core.api.sync.RedisCommands;
import org.arguslog.worker.stream.application.port.StreamEntryHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Hands an entry to the handler and acknowledges it when the handler says so. */
final class EntryDelivery {

  private static final Logger log = LoggerFactory.getLogger(EntryDelivery.class);

  private final StreamSubscription subscription;
  private final StreamEntryHandler handler;

  EntryDelivery(StreamSubscription subscription, StreamEntryHandler handler) {
    this.subscription = subscription;
    this.handler = handler;
  }

  /** A failure concerns this entry only: it is logged and the entry stays pending. */
  void deliver(RedisCommands<String, String> redis, StreamMessage<String, String> entry) {
    try {
      if (handler.handle(entry.getId(), entry.getBody())
          == StreamEntryHandler.Outcome.ACKNOWLEDGE) {
        redis.xack(subscription.streamKey(), subscription.group(), entry.getId());
      }
    } catch (RuntimeException e) {
      log.warn(
          "entry {} of stream {} failed; it stays pending",
          entry.getId(),
          subscription.streamKey(),
          e);
    }
  }
}

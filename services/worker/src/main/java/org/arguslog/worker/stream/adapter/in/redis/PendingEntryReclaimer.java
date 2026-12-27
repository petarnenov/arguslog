package org.arguslog.worker.stream.adapter.in.redis;

import io.lettuce.core.Consumer;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.models.stream.PendingMessage;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.arguslog.worker.stream.application.port.StreamEntryHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Takes over the entries that were delivered to some consumer of the group and never acknowledged,
 * for instance because its pod died. Not thread safe: the owning consumer thread drives it.
 */
public class PendingEntryReclaimer {

  private static final Logger log = LoggerFactory.getLogger(PendingEntryReclaimer.class);

  private final StreamSubscription subscription;
  private final StreamReclaimProperties properties;
  private final EntryDelivery delivery;
  private long nextRunNanos = System.nanoTime();

  public PendingEntryReclaimer(
      StreamSubscription subscription,
      StreamEntryHandler handler,
      StreamReclaimProperties properties) {
    this.subscription = subscription;
    this.properties = properties;
    this.delivery = new EntryDelivery(subscription, handler);
  }

  public void reclaimIfDue(RedisCommands<String, String> redis, BooleanSupplier stopRequested) {
    if (System.nanoTime() - nextRunNanos < 0) {
      return;
    }
    nextRunNanos = System.nanoTime() + properties.interval().toNanos();
    reclaim(redis, stopRequested);
  }

  /** Walks the whole pending list, so that entries which keep failing cannot hide later ones. */
  public void reclaim(RedisCommands<String, String> redis, BooleanSupplier stopRequested) {
    String from = "-";
    List<PendingMessage> page;
    do {
      page =
          redis.xpending(
              subscription.streamKey(),
              subscription.group(),
              Range.create(from, "+"),
              Limit.from(properties.pageSize()));
      for (PendingMessage pending : page) {
        if (stopRequested.getAsBoolean()) {
          return;
        }
        if (pending.getMsSinceLastDelivery() >= properties.minIdle().toMillis()) {
          takeOver(redis, pending.getId());
        }
        from = following(pending.getId());
      }
    } while (page.size() == properties.pageSize());
  }

  private void takeOver(RedisCommands<String, String> redis, String entryId) {
    try {
      // Claimed one at a time: the idle time of an entry still waiting here keeps growing.
      List<StreamMessage<String, String>> claimed =
          redis.xclaim(
              subscription.streamKey(),
              Consumer.from(subscription.group(), subscription.consumerName()),
              properties.minIdle().toMillis(),
              entryId);
      for (StreamMessage<String, String> entry : claimed) {
        log.warn("reclaimed entry {} of stream {}", entryId, subscription.streamKey());
        delivery.deliver(redis, entry);
      }
    } catch (RuntimeException e) {
      log.warn("could not reclaim entry {} of stream {}", entryId, subscription.streamKey(), e);
    }
  }

  private static String following(String entryId) {
    int separator = entryId.indexOf('-');
    long sequence = Long.parseLong(entryId.substring(separator + 1));
    return entryId.substring(0, separator + 1) + (sequence + 1);
  }
}

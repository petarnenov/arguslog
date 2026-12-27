package org.arguslog.worker.stream.adapter.in.redis;

import io.lettuce.core.Consumer;
import io.lettuce.core.RedisBusyException;
import io.lettuce.core.RedisClient;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.XGroupCreateArgs;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.arguslog.worker.stream.application.port.StreamEntryHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads one stream as a member of a consumer group, on its own thread and connection, and
 * acknowledges each entry explicitly after it was handled. Can be started once.
 */
public final class RedisStreamConsumer {

  private static final Logger log = LoggerFactory.getLogger(RedisStreamConsumer.class);
  private static final Duration RETRY_PAUSE = Duration.ofSeconds(1);
  private static final Duration COMMAND_TIMEOUT_MARGIN = Duration.ofSeconds(10);

  private final RedisClient client;
  private final StreamSubscription subscription;
  private final EntryDelivery delivery;
  private final PendingEntryReclaimer reclaimer;
  private final CountDownLatch stopSignal = new CountDownLatch(1);
  private final Thread thread;

  public RedisStreamConsumer(
      RedisClient client,
      StreamSubscription subscription,
      StreamEntryHandler handler,
      StreamReclaimProperties reclaim) {
    this.client = client;
    this.subscription = subscription;
    this.delivery = new EntryDelivery(subscription, handler);
    this.reclaimer = new PendingEntryReclaimer(subscription, handler, reclaim);
    this.thread = new Thread(this::run, "stream-" + subscription.streamKey());
  }

  public void start() {
    thread.start();
  }

  /** No further entry is handled; the one in progress is finished. */
  public void requestStop() {
    stopSignal.countDown();
  }

  /** Waits for the thread to end and interrupts it if it does not do so in time. */
  public void awaitStop(Duration timeout) {
    try {
      if (!thread.join(timeout)) {
        log.warn("consumer of {} did not stop in {}", subscription.streamKey(), timeout);
        thread.interrupt();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private boolean stopRequested() {
    return stopSignal.getCount() == 0;
  }

  private void run() {
    while (!stopRequested()) {
      try (StatefulRedisConnection<String, String> connection = client.connect()) {
        connection.setTimeout(subscription.blockTime().plus(COMMAND_TIMEOUT_MARGIN));
        consume(connection.sync());
      } catch (RuntimeException e) {
        if (!stopRequested()) {
          log.warn("poll of stream {} failed, will retry", subscription.streamKey(), e);
          pause();
        }
      }
    }
  }

  private void consume(RedisCommands<String, String> redis) {
    ensureGroup(redis);
    while (!stopRequested()) {
      reclaimer.reclaimIfDue(redis, this::stopRequested);
      if (!stopRequested()) {
        deliverNewEntries(redis);
      }
    }
  }

  private void ensureGroup(RedisCommands<String, String> redis) {
    try {
      redis.xgroupCreate(
          XReadArgs.StreamOffset.from(subscription.streamKey(), "0"),
          subscription.group(),
          XGroupCreateArgs.Builder.mkstream());
      log.info(
          "created consumer group {} on stream {}", subscription.group(), subscription.streamKey());
    } catch (RedisBusyException e) {
      log.debug("consumer group {} already exists", subscription.group());
    }
  }

  private void deliverNewEntries(RedisCommands<String, String> redis) {
    for (StreamMessage<String, String> entry : read(redis)) {
      if (stopRequested()) {
        return;
      }
      delivery.deliver(redis, entry);
    }
  }

  @SuppressWarnings("unchecked") // generic varargs of the client API
  private List<StreamMessage<String, String>> read(RedisCommands<String, String> redis) {
    return redis.xreadgroup(
        Consumer.from(subscription.group(), subscription.consumerName()),
        XReadArgs.Builder.block(subscription.blockTime()).count(subscription.batchSize()),
        XReadArgs.StreamOffset.lastConsumed(subscription.streamKey()));
  }

  private void pause() {
    try {
      if (stopSignal.await(RETRY_PAUSE.toMillis(), TimeUnit.MILLISECONDS)) {
        log.debug("stop requested while waiting to retry");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      requestStop();
    }
  }
}

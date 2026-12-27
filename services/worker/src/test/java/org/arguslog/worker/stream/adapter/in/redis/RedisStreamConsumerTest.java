package org.arguslog.worker.stream.adapter.in.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.Consumer;
import io.lettuce.core.KillArgs;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.XGroupCreateArgs;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.models.stream.PendingMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.arguslog.worker.stream.application.port.StreamEntryHandler;
import org.arguslog.worker.stream.application.port.StreamEntryHandler.Outcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class RedisStreamConsumerTest {

  private static final String STREAM = "stream-under-test";
  private static final String GROUP = "group-under-test";
  private static final Duration BOUND = Duration.ofSeconds(20);
  private static final StreamSubscription SUBSCRIPTION =
      new StreamSubscription(STREAM, GROUP, "live", 10, Duration.ofMillis(100));

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  private final List<String> handled = new CopyOnWriteArrayList<>();
  private RedisClient client;
  private StatefulRedisConnection<String, String> connection;
  private RedisCommands<String, String> redis;

  @BeforeEach
  void connect() {
    client = RedisClient.create(redisUri());
    connection = client.connect();
    redis = connection.sync();
    redis.flushall();
  }

  @AfterEach
  void disconnect() {
    connection.close();
    client.shutdown();
  }

  @Test
  void acknowledgesOnlyWhatTheHandlerIsDoneWith() {
    String done = publish("done");
    String kept = publish("keep");
    String failed = publish("fail");
    String after = publish("done");
    RedisStreamConsumer consumer = consumer(recording(), noReclaim());

    consumer.start();
    await().atMost(BOUND).until(() -> handled.size() == 4);
    consumer.requestStop();
    consumer.awaitStop(BOUND);

    assertThat(handled).containsExactly(done, kept, failed, after);
    assertThat(pendingIds()).containsExactly(kept, failed);
  }

  @Test
  void reclaimsEveryPageAndAFailingEntryDoesNotHideTheOthers() {
    List<String> published = new ArrayList<>();
    published.add(publish("fail"));
    published.add(publish("keep"));
    for (int i = 0; i < 5; i++) {
      published.add(publish("done"));
    }
    leaveToDeadConsumer();

    reclaimer(new StreamReclaimProperties(Duration.ZERO, Duration.ofHours(1), 2))
        .reclaim(redis, () -> false);

    assertThat(handled).containsExactlyElementsOf(published);
    assertThat(pendingIds()).containsExactly(published.get(0), published.get(1));
    assertThat(pending()).allSatisfy(entry -> assertThat(entry.getConsumer()).isEqualTo("live"));
  }

  @Test
  void leavesAnEntryThatHasNotBeenIdleLongEnough() {
    publish("done");
    leaveToDeadConsumer();

    reclaimer(new StreamReclaimProperties(Duration.ofHours(1), Duration.ofHours(1), 100))
        .reclaim(redis, () -> false);

    assertThat(handled).isEmpty();
    assertThat(pending()).extracting(PendingMessage::getConsumer).containsExactly("dead");
  }

  @Test
  void reclaimsNothingMoreOnceAStopIsRequested() {
    publish("done");
    leaveToDeadConsumer();

    reclaimer(new StreamReclaimProperties(Duration.ZERO, Duration.ofHours(1), 100))
        .reclaim(redis, () -> true);

    assertThat(handled).isEmpty();
  }

  @Test
  void reclaimsAgainOnlyAfterTheInterval() {
    publish("keep");
    leaveToDeadConsumer();
    PendingEntryReclaimer reclaimer =
        reclaimer(new StreamReclaimProperties(Duration.ZERO, Duration.ofHours(1), 100));

    reclaimer.reclaimIfDue(redis, () -> false);
    reclaimer.reclaimIfDue(redis, () -> false);

    assertThat(handled).hasSize(1);
  }

  @Test
  void stopFinishesTheEntryInHandAndTakesNoOther() throws InterruptedException {
    String first = publish("done");
    publish("done");
    CountDownLatch inHand = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    RedisStreamConsumer consumer =
        consumer(
            (id, fields) -> {
              inHand.countDown();
              awaitRelease(release);
              handled.add(id);
              return Outcome.ACKNOWLEDGE;
            },
            noReclaim());
    consumer.start();
    assertThat(inHand.await(BOUND.toSeconds(), TimeUnit.SECONDS)).isTrue();

    consumer.requestStop();
    release.countDown();
    consumer.awaitStop(BOUND);

    assertThat(handled).containsExactly(first);
    assertThat(pendingIds()).hasSize(1).doesNotContain(first);
  }

  @Test
  void stopIsBoundedWhenTheHandlerDoesNotReturn() throws InterruptedException {
    publish("done");
    CountDownLatch inHand = new CountDownLatch(1);
    CountDownLatch interrupted = new CountDownLatch(1);
    RedisStreamConsumer consumer =
        consumer(
            (id, fields) -> {
              inHand.countDown();
              try {
                new CountDownLatch(1).await();
              } catch (InterruptedException e) {
                interrupted.countDown();
              }
              return Outcome.KEEP;
            },
            noReclaim());
    consumer.start();
    assertThat(inHand.await(BOUND.toSeconds(), TimeUnit.SECONDS)).isTrue();

    consumer.requestStop();
    long started = System.nanoTime();
    consumer.awaitStop(Duration.ofMillis(500));

    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    assertThat(interrupted.await(BOUND.toSeconds(), TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void handlesNewEntriesAfterTheStreamIsDeletedWhileRunning() {
    RedisStreamConsumer consumer = startWithOneHandledEntry(client);

    redis.del(STREAM);
    String afterLoss = publish("done");

    assertHandledAndAcknowledged(afterLoss);
    consumer.requestStop();
    consumer.awaitStop(BOUND);
  }

  @Test
  void handlesNewEntriesAfterTheGroupIsDestroyedWhileRunning() {
    RedisStreamConsumer consumer = startWithOneHandledEntry(client);

    redis.xgroupDestroy(STREAM, GROUP);
    String afterLoss = publish("done");

    assertHandledAndAcknowledged(afterLoss);
    consumer.requestStop();
    consumer.awaitStop(BOUND);
  }

  @Test
  void opensANewConnectionAfterItsConnectionIsLost() {
    // Without auto-reconnect the loss reaches the consumer instead of being hidden by the client.
    RedisClient withoutReconnect = RedisClient.create(redisUri());
    withoutReconnect.setOptions(ClientOptions.builder().autoReconnect(false).build());
    try {
      RedisStreamConsumer consumer = startWithOneHandledEntry(withoutReconnect);

      redis.clientKill(KillArgs.Builder.typeNormal().skipme());
      String afterLoss = publish("done");

      assertHandledAndAcknowledged(afterLoss);
      consumer.requestStop();
      consumer.awaitStop(BOUND);
    } finally {
      withoutReconnect.shutdown();
    }
  }

  @Test
  void keepsTryingUntilTheServerCanBeReached() {
    RedisClient unreachableAtFirst = mock(RedisClient.class);
    when(unreachableAtFirst.connect())
        .thenThrow(new RedisConnectionException("refused"))
        .thenThrow(new RedisConnectionException("refused"))
        .thenAnswer(call -> client.connect());

    RedisStreamConsumer consumer = startWithOneHandledEntry(unreachableAtFirst);

    verify(unreachableAtFirst, times(3)).connect();
    consumer.requestStop();
    consumer.awaitStop(BOUND);
  }

  @Test
  void anInterruptedWaitForStopKeepsTheInterrupt() {
    RedisStreamConsumer consumer = startWithOneHandledEntry(client);
    consumer.requestStop();

    Thread.currentThread().interrupt();
    consumer.awaitStop(BOUND);

    assertThat(Thread.interrupted()).isTrue();
    consumer.awaitStop(BOUND);
  }

  private RedisStreamConsumer startWithOneHandledEntry(RedisClient consumerClient) {
    String first = publish("done");
    RedisStreamConsumer consumer =
        new RedisStreamConsumer(consumerClient, SUBSCRIPTION, recording(), noReclaim());
    consumer.start();
    assertHandledAndAcknowledged(first);
    return consumer;
  }

  private void assertHandledAndAcknowledged(String id) {
    await().atMost(BOUND).until(() -> handled.contains(id));
    await().atMost(BOUND).untilAsserted(() -> assertThat(pendingIds()).isEmpty());
  }

  private static String redisUri() {
    return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
  }

  private StreamEntryHandler recording() {
    return (id, fields) -> {
      handled.add(id);
      return switch (fields.get("action")) {
        case "keep" -> Outcome.KEEP;
        case "fail" -> throw new IllegalStateException("handler failure");
        default -> Outcome.ACKNOWLEDGE;
      };
    };
  }

  private RedisStreamConsumer consumer(
      StreamEntryHandler handler, StreamReclaimProperties reclaim) {
    return new RedisStreamConsumer(client, SUBSCRIPTION, handler, reclaim);
  }

  private PendingEntryReclaimer reclaimer(StreamReclaimProperties properties) {
    return new PendingEntryReclaimer(SUBSCRIPTION, recording(), properties);
  }

  private static StreamReclaimProperties noReclaim() {
    return new StreamReclaimProperties(Duration.ofHours(1), Duration.ofHours(1), 100);
  }

  private static void awaitRelease(CountDownLatch latch) {
    try {
      latch.await(BOUND.toSeconds(), TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      throw new IllegalStateException(e);
    }
  }

  private String publish(String action) {
    return redis.xadd(STREAM, Map.of("action", action));
  }

  @SuppressWarnings("unchecked") // generic varargs of the client API
  private void leaveToDeadConsumer() {
    redis.xgroupCreate(
        XReadArgs.StreamOffset.from(STREAM, "0"), GROUP, XGroupCreateArgs.Builder.mkstream());
    redis.xreadgroup(Consumer.from(GROUP, "dead"), XReadArgs.StreamOffset.lastConsumed(STREAM));
  }

  private List<PendingMessage> pending() {
    return redis.xpending(STREAM, GROUP, Range.unbounded(), Limit.from(100));
  }

  private List<String> pendingIds() {
    return pending().stream().map(PendingMessage::getId).toList();
  }
}

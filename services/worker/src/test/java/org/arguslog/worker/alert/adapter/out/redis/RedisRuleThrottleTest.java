package org.arguslog.worker.alert.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import java.time.Duration;
import org.arguslog.worker.alert.application.port.RuleThrottle;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class RedisRuleThrottleTest {

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  private static RedisClient client;
  private static StatefulRedisConnection<String, String> redis;
  private static RuleThrottle throttle;

  @BeforeAll
  static void boot() {
    client = RedisClient.create("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
    redis = client.connect();
    throttle = new RedisRuleThrottle(() -> redis);
  }

  @AfterAll
  static void stop() {
    if (redis != null) redis.close();
    if (client != null) client.shutdown();
  }

  @BeforeEach
  void clean() {
    redis.sync().flushall();
  }

  @Test
  void firstFireWinsAndRestAreThrottledWithinWindow() {
    assertThat(throttle.tryFire(42L, 60)).isTrue();
    assertThat(throttle.tryFire(42L, 60)).isFalse();
    assertThat(throttle.tryFire(42L, 60)).isFalse();
  }

  @Test
  void differentRulesHaveIndependentGates() {
    assertThat(throttle.tryFire(1L, 60)).isTrue();
    assertThat(throttle.tryFire(2L, 60)).isTrue();
    assertThat(throttle.tryFire(1L, 60)).isFalse();
    assertThat(throttle.tryFire(2L, 60)).isFalse();
  }

  @Test
  void zeroOrNegativeThrottleAlwaysFires() {
    assertThat(throttle.tryFire(99L, 0)).isTrue();
    assertThat(throttle.tryFire(99L, 0)).isTrue();
    assertThat(throttle.tryFire(99L, -5)).isTrue();
  }

  @Test
  void firesAnywayWhenRedisDoesNotAnswer() {
    StatefulRedisConnection<String, String> lost = client.connect();
    lost.close();

    assertThat(new RedisRuleThrottle(() -> lost).tryFire(5L, 60)).isTrue();
  }

  @Test
  void gateReleasesAfterTtl() {
    assertThat(throttle.tryFire(7L, 1)).isTrue();
    assertThat(throttle.tryFire(7L, 1)).isFalse();
    await()
        .atMost(Duration.ofSeconds(3))
        .pollInterval(Duration.ofMillis(200))
        .until(() -> throttle.tryFire(7L, 1));
  }
}

package org.arguslog.worker.alert.adapter.out.redis;

import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;
import java.time.Instant;
import org.arguslog.worker.alert.application.port.RuleThrottle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Atomic SET NX EX gate keyed on {@code alert:throttle:{ruleId}}. The value is the firing timestamp
 * — only useful for human debugging via {@code redis-cli GET}; logic only cares about presence.
 *
 * <p>If Redis is unreachable the gate fails open ({@code tryFire == true}) with a warn log.
 */
@Singleton
public class RedisRuleThrottle implements RuleThrottle {

  private static final Logger log = LoggerFactory.getLogger(RedisRuleThrottle.class);
  private static final String KEY_PREFIX = "alert:throttle:";

  private final Provider<StatefulRedisConnection<String, String>> redis;

  public RedisRuleThrottle(Provider<StatefulRedisConnection<String, String>> redis) {
    this.redis = redis;
  }

  @Override
  public boolean tryFire(long ruleId, int throttleSeconds) {
    if (throttleSeconds <= 0) return true; // throttling disabled for this rule
    String key = KEY_PREFIX + ruleId;
    try {
      String reply =
          redis
              .get()
              .sync()
              .set(key, Instant.now().toString(), SetArgs.Builder.nx().ex(throttleSeconds));
      return "OK".equals(reply); // no reply value means the key already exists
    } catch (RuntimeException e) {
      log.warn(
          "redis throttle check for rule {} failed; firing anyway: {}", ruleId, e.getMessage());
      return true;
    }
  }
}

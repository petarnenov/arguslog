package org.arguslog.worker.stream.adapter.in.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.lettuce.core.Consumer;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.models.stream.PendingMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.arguslog.worker.stream.application.port.StreamEntryHandler.Outcome;
import org.junit.jupiter.api.Test;

class PendingEntryReclaimerFailureTest {

  private static final StreamSubscription SUBSCRIPTION =
      new StreamSubscription("stream", "group", "live", 10, Duration.ofMillis(100));

  @Test
  @SuppressWarnings("unchecked") // the client API is generic
  void anEntryThatCannotBeClaimedDoesNotStopTheOthers() {
    RedisCommands<String, String> redis = mock(RedisCommands.class);
    when(redis.xpending(eq("stream"), eq("group"), any(Range.class), any(Limit.class)))
        .thenReturn(List.of(pending("1-0"), pending("2-0")));
    when(redis.xclaim(eq("stream"), any(Consumer.class), anyLong(), eq("1-0")))
        .thenThrow(new RedisCommandExecutionException("claim refused"));
    when(redis.xclaim(eq("stream"), any(Consumer.class), anyLong(), eq("2-0")))
        .thenReturn(List.of(new StreamMessage<>("stream", "2-0", Map.of())));
    List<String> handled = new ArrayList<>();

    new PendingEntryReclaimer(
            SUBSCRIPTION,
            (id, fields) -> {
              handled.add(id);
              return Outcome.ACKNOWLEDGE;
            },
            new StreamReclaimProperties(Duration.ZERO, Duration.ofHours(1), 100))
        .reclaim(redis, () -> false);

    assertThat(handled).containsExactly("2-0");
    verify(redis).xack("stream", "group", "2-0");
  }

  private static PendingMessage pending(String id) {
    return new PendingMessage(id, "dead", 1_000, 1);
  }
}

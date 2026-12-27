package org.arguslog.worker.stream.adapter.in.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

import io.micronaut.context.event.ShutdownEvent;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class StreamConsumerLifecycleTest {

  @Test
  void stopAsksEveryConsumerToStopBeforeWaitingAndSharesOneDeadline() {
    RedisStreamConsumer first = mock(RedisStreamConsumer.class);
    RedisStreamConsumer second = mock(RedisStreamConsumer.class);

    new StreamConsumerLifecycle(List.of(first, second)).stop(mock(ShutdownEvent.class));

    ArgumentCaptor<Duration> firstWait = ArgumentCaptor.forClass(Duration.class);
    ArgumentCaptor<Duration> secondWait = ArgumentCaptor.forClass(Duration.class);
    InOrder order = inOrder(first, second);
    order.verify(first).requestStop();
    order.verify(second).requestStop();
    order.verify(first).awaitStop(firstWait.capture());
    order.verify(second).awaitStop(secondWait.capture());
    assertThat(firstWait.getValue()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(15));
    assertThat(secondWait.getValue()).isPositive().isLessThan(firstWait.getValue());
  }
}

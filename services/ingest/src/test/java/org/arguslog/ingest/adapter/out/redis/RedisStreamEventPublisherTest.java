package org.arguslog.ingest.adapter.out.redis;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.arguslog.ingest.domain.EventEnvelope;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class RedisStreamEventPublisherTest {

  @Test
  @SuppressWarnings("unchecked")
  void absentClientAddressAndUserAgentArePublishedAsEmptyFields() {
    StatefulRedisConnection<String, String> connection = mock(StatefulRedisConnection.class);
    RedisCommands<String, String> commands = mock(RedisCommands.class);
    Mockito.when(connection.sync()).thenReturn(commands);
    UUID eventId = UUID.randomUUID();

    new RedisStreamEventPublisher(() -> connection, "stream")
        .publish(new EventEnvelope(eventId, 7L, "key", Instant.EPOCH, "{}", null, null));

    verify(commands)
        .xadd(
            "stream",
            Map.of(
                "eventId", eventId.toString(),
                "projectId", "7",
                "dsnPublicKey", "key",
                "receivedAt", "1970-01-01T00:00:00Z",
                "rawPayload", "{}",
                "clientIp", "",
                "userAgent", ""));
  }
}

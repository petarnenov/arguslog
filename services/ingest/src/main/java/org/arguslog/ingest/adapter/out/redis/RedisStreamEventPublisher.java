package org.arguslog.ingest.adapter.out.redis;

import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.context.annotation.Property;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;
import java.util.Map;
import org.arguslog.ingest.application.port.EventStreamPublisher;
import org.arguslog.ingest.domain.EventEnvelope;

@Singleton
public class RedisStreamEventPublisher implements EventStreamPublisher {

  private final Provider<StatefulRedisConnection<String, String>> redis;
  private final String streamKey;

  /**
   * @param redis resolved on first use, so that the service starts while Redis is unreachable
   */
  public RedisStreamEventPublisher(
      Provider<StatefulRedisConnection<String, String>> redis,
      @Property(name = "arguslog.ingest.stream-key", defaultValue = "events:incoming")
          String streamKey) {
    this.redis = redis;
    this.streamKey = streamKey;
  }

  @Override
  public void publish(EventEnvelope envelope) {
    redis
        .get()
        .sync()
        .xadd(
            streamKey,
            Map.of(
                "eventId", envelope.eventId().toString(),
                "projectId", String.valueOf(envelope.projectId()),
                "dsnPublicKey", envelope.dsnPublicKey(),
                "receivedAt", envelope.receivedAt().toString(),
                "rawPayload", envelope.rawPayload(),
                "clientIp", nullSafe(envelope.clientIp()),
                "userAgent", nullSafe(envelope.userAgent())));
  }

  private static String nullSafe(String value) {
    return value == null ? "" : value;
  }
}

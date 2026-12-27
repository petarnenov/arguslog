package org.arguslog.worker.event.adapter.out.redis;

import io.lettuce.core.api.StatefulRedisConnection;
import io.micronaut.context.annotation.Property;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;
import java.util.HashMap;
import java.util.Map;
import org.arguslog.worker.event.application.port.PersistedEventPublisher;
import org.arguslog.worker.event.domain.PersistedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Wire format mirrors the ingest publisher's choice (string-keyed map record) so the listener
 * round-trips without a custom serializer. Stream key defaults to {@code events:persisted}; the
 * dispatcher consumes via the {@code worker-alerts} consumer group so back-pressure cannot stall
 * event ingestion.
 *
 * <p>Tags get nested as a JSON-encoded string in the {@code tags} field so the surrounding
 * map-record shape stays primitive (Redis Streams require string values). Empty / null tags land as
 * {@code "{}"} so the listener can always parse without a null-guard branch.
 */
@Singleton
public class RedisPersistedEventPublisher implements PersistedEventPublisher {

  private static final Logger log = LoggerFactory.getLogger(RedisPersistedEventPublisher.class);

  private final Provider<StatefulRedisConnection<String, String>> redis;
  private final ObjectMapper mapper;
  private final String streamKey;

  public RedisPersistedEventPublisher(
      Provider<StatefulRedisConnection<String, String>> redis,
      ObjectMapper mapper,
      @Property(name = "arguslog.worker.persisted-stream-key", defaultValue = "events:persisted")
          String streamKey) {
    this.redis = redis;
    this.mapper = mapper;
    this.streamKey = streamKey;
  }

  @Override
  public void publish(PersistedEvent event) {
    Map<String, String> entry = new HashMap<>();
    entry.put("issueId", String.valueOf(event.issueId()));
    entry.put("projectId", String.valueOf(event.projectId()));
    entry.put("level", event.level());
    entry.put("newIssue", String.valueOf(event.newIssue()));
    entry.put("occurrenceCount", String.valueOf(event.occurrenceCount()));
    entry.put("firstSeenAt", event.firstSeenAt().toString());
    entry.put("lastSeenAt", event.lastSeenAt().toString());
    entry.put("tags", encodeTags(event.tags()));
    redis.get().sync().xadd(streamKey, entry);
  }

  private String encodeTags(Map<String, String> tags) {
    if (tags == null || tags.isEmpty()) return "{}";
    try {
      return mapper.writeValueAsString(tags);
    } catch (JacksonException e) {
      log.warn("could not encode tags for stream entry; emitting empty: {}", e.getMessage());
      return "{}";
    }
  }
}

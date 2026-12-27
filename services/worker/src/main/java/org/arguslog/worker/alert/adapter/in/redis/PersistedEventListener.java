package org.arguslog.worker.alert.adapter.in.redis;

import java.time.Instant;
import java.util.Map;
import org.arguslog.worker.alert.application.EvaluatePersistedEventUseCase;
import org.arguslog.worker.event.domain.PersistedEvent;
import org.arguslog.worker.stream.application.port.StreamEntryHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads {@code events:persisted} on the {@code worker-alerts} consumer group, parses the wire
 * format produced by {@link
 * org.arguslog.worker.event.adapter.out.redis.RedisPersistedEventPublisher}, and runs the rule
 * evaluator. Acks every message — evaluation never throws (the use case wraps any failure as "no
 * matches"), and a poison entry shouldn't loop forever.
 */
public class PersistedEventListener implements StreamEntryHandler {

  private static final Logger log = LoggerFactory.getLogger(PersistedEventListener.class);
  private static final TypeReference<Map<String, String>> TAGS_TYPE = new TypeReference<>() {};

  private final EvaluatePersistedEventUseCase useCase;
  private final ObjectMapper mapper;

  public PersistedEventListener(EvaluatePersistedEventUseCase useCase, ObjectMapper mapper) {
    this.useCase = useCase;
    this.mapper = mapper;
  }

  @Override
  public Outcome handle(String entryId, Map<String, String> fields) {
    PersistedEvent event;
    try {
      event = parse(fields);
    } catch (RuntimeException e) {
      log.warn("dropping malformed persisted-event entry id={}: {}", entryId, e.getMessage());
      return Outcome.ACKNOWLEDGE;
    }

    try {
      useCase.evaluate(event);
    } catch (RuntimeException e) {
      log.warn("rule evaluation failed for issue {}: {}", event.issueId(), e.getMessage());
      // intentional: ack anyway. A flaky DB will retry on the next event; we don't want one bad
      // event to clog the alerts pipeline behind it.
    }
    return Outcome.ACKNOWLEDGE;
  }

  private PersistedEvent parse(Map<String, String> v) {
    return new PersistedEvent(
        Long.parseLong(require(v, "issueId")),
        Long.parseLong(require(v, "projectId")),
        require(v, "level"),
        Boolean.parseBoolean(v.getOrDefault("newIssue", "false")),
        Long.parseLong(require(v, "occurrenceCount")),
        Instant.parse(require(v, "firstSeenAt")),
        Instant.parse(require(v, "lastSeenAt")),
        parseTags(v.get("tags")));
  }

  private Map<String, String> parseTags(String encoded) {
    if (encoded == null || encoded.isBlank()) return Map.of();
    try {
      Map<String, String> parsed = mapper.readValue(encoded, TAGS_TYPE);
      return parsed == null ? Map.of() : parsed;
    } catch (Exception e) {
      // Forward-compat: an older publisher that didn't emit tags lands here too. Empty map
      // means tag-clause rules simply don't fire — no crash.
      return Map.of();
    }
  }

  private static String require(Map<String, String> v, String key) {
    String value = v.get(key);
    if (value == null) throw new IllegalArgumentException("missing field: " + key);
    return value;
  }
}

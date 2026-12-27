package org.arguslog.worker.event.adapter.in.redis;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.arguslog.worker.event.application.ProcessEventUseCase;
import org.arguslog.worker.event.application.ProcessEventUseCase.Result;
import org.arguslog.worker.event.domain.IncomingEvent;
import org.arguslog.worker.stream.application.port.StreamEntryHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bridges one stream entry to {@link ProcessEventUseCase}. Only a transient failure keeps the entry
 * pending, so that it is delivered again.
 */
public class RedisStreamEventListener implements StreamEntryHandler {

  private static final Logger log = LoggerFactory.getLogger(RedisStreamEventListener.class);

  private final ProcessEventUseCase useCase;

  public RedisStreamEventListener(ProcessEventUseCase useCase) {
    this.useCase = useCase;
  }

  @Override
  public Outcome handle(String entryId, Map<String, String> fields) {
    IncomingEvent event;
    try {
      event = parse(fields);
    } catch (RuntimeException e) {
      log.warn("dropping malformed stream entry id={}: {}", entryId, e.getMessage());
      return Outcome.ACKNOWLEDGE;
    }

    return switch (useCase.process(event)) {
      case Result.Persisted p -> {
        log.debug(
            "event {} → issue {} ({}); ack",
            event.eventId(),
            p.issueId(),
            p.newIssue() ? "new" : "bumped");
        yield Outcome.ACKNOWLEDGE;
      }
      case Result.SalvagedAsUnknown s -> {
        log.info("event {} salvaged as unknown → issue {}; ack", event.eventId(), s.issueId());
        yield Outcome.ACKNOWLEDGE;
      }
      case Result.Rejected r -> {
        log.warn("dropping event {}: {}", event.eventId(), r.reason());
        yield Outcome.ACKNOWLEDGE;
      }
      case Result.Retryable r -> {
        log.warn(
            "event {} transient failure: {}; leaving for redelivery", event.eventId(), r.reason());
        yield Outcome.KEEP;
      }
    };
  }

  private static IncomingEvent parse(Map<String, String> v) {
    return new IncomingEvent(
        UUID.fromString(require(v, "eventId")),
        Long.parseLong(require(v, "projectId")),
        require(v, "dsnPublicKey"),
        Instant.parse(require(v, "receivedAt")),
        require(v, "rawPayload"),
        v.getOrDefault("clientIp", ""),
        v.getOrDefault("userAgent", ""));
  }

  private static String require(Map<String, String> v, String key) {
    String value = v.get(key);
    if (value == null) {
      throw new IllegalArgumentException("missing field: " + key);
    }
    return value;
  }
}

package org.arguslog.worker.event.application;

import org.arguslog.worker.event.domain.IncomingEvent;

/**
 * Drives one event through the worker pipeline. Throws if processing fails — caller decides ack.
 */
public interface ProcessEventUseCase {
  Result process(IncomingEvent event);

  sealed interface Result {
    /** Persisted; safe to ACK the stream message. */
    record Persisted(long issueId, boolean newIssue) implements Result {}

    /** Payload was unparseable; stored under "unknown" fingerprint so it isn't lost. */
    record SalvagedAsUnknown(long issueId) implements Result {}

    /** The store refuses the event for good; safe to ACK, the event is lost. */
    record Rejected(String reason) implements Result {}

    /** Transient failure — caller should NOT ack so Redis redelivers. */
    record Retryable(String reason) implements Result {}
  }
}

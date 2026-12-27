package org.arguslog.worker.event.application.port;

import org.arguslog.worker.event.domain.Fingerprint;

/** Pure function: SDK payload (raw JSON) → fingerprint + display fields. Total — never throws. */
public interface Fingerprinter {
  Fingerprint compute(String rawPayload);
}

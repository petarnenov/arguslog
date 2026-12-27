package org.arguslog.worker.stream.application.port;

import java.util.Map;

/** Processes one stream entry and decides what happens to it. */
public interface StreamEntryHandler {

  Outcome handle(String entryId, Map<String, String> fields);

  enum Outcome {
    /** The entry is done with and must not be delivered again. */
    ACKNOWLEDGE,
    /** The entry stays pending and is delivered again later. */
    KEEP
  }
}

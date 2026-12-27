package org.arguslog.worker.characterisation.support;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Stream entries with the field names ingest and the worker itself write. */
public final class Entries {

  private Entries() {}

  public static Map<String, String> event(long projectId, UUID eventId, String payload) {
    return Map.of(
        "eventId",
        eventId.toString(),
        "projectId",
        Long.toString(projectId),
        "dsnPublicKey",
        "public-key",
        "receivedAt",
        Instant.now().toString(),
        "rawPayload",
        payload,
        "clientIp",
        "203.0.113.7",
        "userAgent",
        "characterisation/1.0");
  }

  public static Map<String, String> alert(long projectId, long issueId) {
    return Map.of(
        "issueId",
        Long.toString(issueId),
        "projectId",
        Long.toString(projectId),
        "level",
        "error",
        "newIssue",
        "true",
        "occurrenceCount",
        "3",
        "firstSeenAt",
        "2026-01-02T03:04:05Z",
        "lastSeenAt",
        "2026-01-02T04:05:06Z",
        "tags",
        "{}");
  }
}

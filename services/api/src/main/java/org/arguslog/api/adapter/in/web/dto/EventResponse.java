package org.arguslog.api.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.arguslog.api.adapter.in.web.docs.JsonNodeSchema;
import org.arguslog.api.domain.Event;
import tools.jackson.databind.JsonNode;

public record EventResponse(
    UUID id,
    @JsonProperty("issueId") long issueId,
    @JsonProperty("projectId") long projectId,
    @JsonProperty("receivedAt") Instant receivedAt,
    @Schema(ref = JsonNodeSchema.REF) JsonNode payload) {

  public static EventResponse from(Event event) {
    return new EventResponse(
        event.id(), event.issueId(), event.projectId(), event.receivedAt(), event.payload());
  }
}

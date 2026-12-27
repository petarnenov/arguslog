package org.arguslog.api.alerts.adapter.in.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.arguslog.api.adapter.in.web.docs.JsonNodeSchema;
import tools.jackson.databind.JsonNode;

/*
 * Wire format for create + update. {@code kind} is only honored on create — updates can't change
 * the kind, since dispatchers index by it.
 */
public record AlertDestinationRequest(
    String kind, String name, @Schema(ref = JsonNodeSchema.REF) JsonNode config) {}

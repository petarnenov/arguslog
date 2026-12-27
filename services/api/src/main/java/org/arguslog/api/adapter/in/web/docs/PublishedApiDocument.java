package org.arguslog.api.adapter.in.web.docs;

import io.micronaut.core.io.ResourceResolver;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The build-time OpenAPI document as clients know it: each rule below closes one difference between
 * what the generator writes and what the published contract declares.
 */
@Singleton
class PublishedApiDocument {

  private static final String GENERATED = "classpath:META-INF/swagger/openapi.json";

  private final ResourceResolver resources;

  PublishedApiDocument(ResourceResolver resources) {
    this.resources = resources;
  }

  Optional<byte[]> read() {
    return resources.getResourceAsStream(GENERATED).map(PublishedApiDocument::publish);
  }

  private static byte[] publish(InputStream generated) {
    JsonMapper mapper = JsonMapper.shared();
    try (generated) {
      JsonNode document = mapper.readTree(generated);
      document.forEach(PublishedApiDocument::removeDerivedNullness);
      document.path("paths").forEach(PublishedApiDocument::publishQueryParameters);
      declareFreeFormJsonComponent(document);
      return mapper.writeValueAsBytes(document);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // The generator derives these from Java nullness; the published contract declares neither.
  private static void removeDerivedNullness(JsonNode node) {
    if (node instanceof ObjectNode object) {
      removeWhen(object, "nullable", object.path("nullable").isBoolean());
      removeWhen(object, "required", object.path("required").isArray());
    }
    node.forEach(PublishedApiDocument::removeDerivedNullness);
  }

  private static void publishQueryParameters(JsonNode path) {
    path.forEach(
        operation ->
            operation.path("parameters").forEach(PublishedApiDocument::publishQueryParameter));
  }

  private static void publishQueryParameter(JsonNode parameter) {
    if (parameter instanceof ObjectNode query && "query".equals(query.path("in").asString())) {
      removeDefaultExplode(query);
      declareOptional(query);
    }
  }

  // The generator states `explode: false` where the published contract states nothing.
  private static void removeDefaultExplode(ObjectNode query) {
    removeWhen(query, "explode", !query.path("explode").asBoolean(true));
  }

  // The published contract states `required` on every query parameter; the generator omits false.
  private static void declareOptional(ObjectNode query) {
    if (!query.has("required")) {
      query.put("required", false);
    }
  }

  private static void declareFreeFormJsonComponent(JsonNode document) {
    if (document.path("components").path("schemas") instanceof ObjectNode schemas) {
      schemas.putObject(JsonNodeSchema.NAME).put("type", "object");
    }
  }

  private static void removeWhen(ObjectNode object, String field, boolean derived) {
    if (derived) {
      object.remove(field);
    }
  }
}

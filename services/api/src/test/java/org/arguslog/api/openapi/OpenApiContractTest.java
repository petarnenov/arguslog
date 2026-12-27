package org.arguslog.api.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The document served at {@code /v3/api-docs}, pretty-printed in the committed key order, is
 * byte-identical to the committed {@code services/api/openapi.json}. An endpoint shape change
 * without an updated snapshot fails CI. To accept a change, run {@code ARGUSLOG_OPENAPI_WRITE=true
 * ./gradlew :services:api:test --tests org.arguslog.api.openapi.OpenApiContractTest} and commit the
 * diff.
 */
class OpenApiContractTest {

  private static final JsonMapper MAPPER =
      JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
  private static final String RELEASE_PATH = "/api/v1/projects/{projectId}/releases/{id}";

  private static JsonNode served;

  @BeforeAll
  static void fetchTheServedDocument() {
    Reply reply;
    try (ApiWebServer api = ApiWebServer.start()) {
      reply = api.anonymous().header("Accept", "application/json").get("/v3/api-docs");
    }
    assertThat(reply.status()).isEqualTo(200);
    served = MAPPER.readTree(reply.body());
  }

  @Test
  void generatedSpecMatchesTheCommittedSnapshot() throws IOException {
    Path snapshot = resolveSnapshotPath();
    String committed = Files.exists(snapshot) ? Files.readString(snapshot) : "";
    String pretty = render(served, committed);
    if (Boolean.parseBoolean(System.getenv().getOrDefault("ARGUSLOG_OPENAPI_WRITE", "false"))) {
      Files.writeString(snapshot, pretty);
      return;
    }

    if (!pretty.equals(committed)) {
      // Left in build/ so a failing CI run can upload it and a human can copy it over.
      Path drift = Path.of("build", "openapi", "openapi.json").toAbsolutePath();
      Files.createDirectories(drift.getParent());
      Files.writeString(drift, pretty);
      throw new AssertionError(
          "OpenAPI spec drifted from " + snapshot + ". Generated copy written to " + drift);
    }
  }

  @Test
  void aRemovedPropertyIsDrift() throws IOException {
    assertDrift(
        document ->
            object(document.at("/components/schemas/ReleaseResponse/properties"))
                .remove("version"));
  }

  @Test
  void aChangedValueIsDrift() throws IOException {
    assertDrift(document -> object(document.path("info")).put("version", "v1"));
  }

  @Test
  void anAddedOperationIsDrift() throws IOException {
    assertDrift(document -> object(document.path("paths").path(RELEASE_PATH)).putObject("options"));
  }

  @Test
  void reorderedArrayElementsAreDrift() throws IOException {
    assertDrift(
        document -> {
          ArrayNode parameters =
              (ArrayNode) document.path("paths").path(RELEASE_PATH).path("get").path("parameters");
          parameters.add(parameters.remove(0));
        });
  }

  private static void assertDrift(Consumer<JsonNode> change) throws IOException {
    String committed = Files.readString(resolveSnapshotPath());
    JsonNode changed = served.deepCopy();
    change.accept(changed);

    assertThat(changed).isNotEqualTo(served);
    assertThat(render(changed, committed)).isNotEqualTo(committed);
  }

  private static ObjectNode object(JsonNode node) {
    return (ObjectNode) node;
  }

  private static String render(JsonNode document, String committed) {
    JsonNode order = committed.isEmpty() ? MAPPER.createObjectNode() : MAPPER.readTree(committed);
    return MAPPER
            .writerWithDefaultPrettyPrinter()
            .writeValueAsString(inCommittedOrder(document, order))
        + "\n";
  }

  // packages/mcp-server generates its catalog from the committed key order, which the served
  // document does not keep.
  private static JsonNode inCommittedOrder(JsonNode node, JsonNode committed) {
    if (node instanceof ObjectNode object) {
      Set<String> names = new LinkedHashSet<>(committed.propertyNames());
      names.retainAll(object.propertyNames());
      names.addAll(object.propertyNames());
      ObjectNode ordered = MAPPER.createObjectNode();
      names.forEach(
          name -> ordered.set(name, inCommittedOrder(object.get(name), committed.path(name))));
      return ordered;
    }
    if (node instanceof ArrayNode array) {
      ArrayNode ordered = MAPPER.createArrayNode();
      for (int index = 0; index < array.size(); index++) {
        ordered.add(inCommittedOrder(array.get(index), committed.path(index)));
      }
      return ordered;
    }
    return node;
  }

  private static Path resolveSnapshotPath() {
    // Tests run from services/api/ under Gradle; from the repo root in some IDE configs.
    Path fromModule = Path.of("openapi.json").toAbsolutePath();
    Path fromRoot = Path.of("services", "api", "openapi.json").toAbsolutePath();
    return Files.exists(fromModule) || !Files.exists(fromRoot) ? fromModule : fromRoot;
  }
}

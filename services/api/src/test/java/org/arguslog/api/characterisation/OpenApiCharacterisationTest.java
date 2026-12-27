package org.arguslog.api.characterisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.arguslog.api.characterisation.support.ApiService;
import org.arguslog.api.characterisation.support.Json;
import org.arguslog.api.characterisation.support.RecordedJson;
import org.arguslog.api.characterisation.support.Reply;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class OpenApiCharacterisationTest {

  private static ApiService api;
  private static Reply document;

  @BeforeAll
  static void start() {
    api = ApiService.start();
    document = api.anonymous().get("/v3/api-docs");
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @Test
  void runtimeDocumentEqualsTheCommittedSnapshotExceptForTheServerAddress() throws IOException {
    Object snapshot = Json.parse(Files.readString(Path.of("openapi.json")));

    assertThat(document.status()).isEqualTo(200);
    assertThat(withoutServers(document.json())).isEqualTo(withoutServers(snapshot));
  }

  @Test
  void operationIdsAreTheRecordedOnes() {
    List<String> operations =
        object(document.object().get("paths")).entrySet().stream()
            .flatMap(
                path ->
                    object(path.getValue()).entrySet().stream()
                        .map(
                            method ->
                                method.getKey()
                                    + " "
                                    + path.getKey()
                                    + " "
                                    + object(method.getValue()).get("operationId")))
            .sorted()
            .toList();

    RecordedJson.assertMatches("openapi-operations", operations);
  }

  private static Map<String, Object> withoutServers(Object openApi) {
    Map<String, Object> copy = new LinkedHashMap<>(object(openApi));
    copy.remove("servers");
    return copy;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> object(Object value) {
    return (Map<String, Object>) value;
  }
}

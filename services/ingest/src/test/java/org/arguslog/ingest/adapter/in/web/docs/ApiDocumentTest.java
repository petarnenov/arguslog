package org.arguslog.ingest.adapter.in.web.docs;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.arguslog.ingest.characterisation.support.Http;
import org.arguslog.ingest.characterisation.support.MicronautIngestLauncher;
import org.arguslog.ingest.characterisation.support.Reply;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** Expected values are those of the document the Spring service published. */
class ApiDocumentTest {

  private static final MicronautIngestLauncher LAUNCHER = new MicronautIngestLauncher();

  private static Http http;

  @BeforeAll
  static void start() {
    http = Http.to(LAUNCHER.start(Map.of("PORT", "-1")));
  }

  @AfterAll
  static void stop() {
    LAUNCHER.close();
  }

  @TestFactory
  Stream<DynamicTest> documentationIsPublic() {
    return Stream.of("/v3/api-docs", "/swagger-ui/index.html", "/swagger/openapi.json")
        .map(
            path ->
                DynamicTest.dynamicTest(
                    path,
                    () -> {
                      Reply reply = http.get(path);

                      assertThat(reply.status()).as(reply.body()).isEqualTo(200);
                      assertThat(reply.body()).isNotBlank();
                    }));
  }

  @Test
  void oldSwaggerUiEntryPointStillResolves() {
    assertThat(http.get("/swagger-ui.html").status()).isEqualTo(302);
  }

  @Test
  void documentDescribesTheOnlyOperation() {
    Map<String, Object> document = http.get("/v3/api-docs").object();

    assertThat(at(document, "paths")).containsOnlyKeys("/api/{projectId}/events");
    assertThat(at(document, "paths", "/api/{projectId}/events")).containsOnlyKeys("post");
    Map<String, Object> operation = at(document, "paths", "/api/{projectId}/events", "post");
    assertThat(operation.get("operationId")).isEqualTo("ingest");
    assertThat(operation.get("tags")).isEqualTo(List.of("event-ingest-controller"));
    assertThat((List<?>) operation.get("parameters"))
        .extracting(
            parameter ->
                ((Map<?, ?>) parameter).get("in") + " " + ((Map<?, ?>) parameter).get("name"))
        .containsExactly("path projectId", "header X-Arguslog-Auth");
    assertThat(at(operation, "requestBody", "content")).containsOnlyKeys("application/json");
    assertThat(at(operation, "requestBody", "content", "application/json", "schema"))
        .isEqualTo(Map.of("type", "string"));
    assertThat(at(operation, "responses")).containsOnlyKeys("200");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> at(Map<String, Object> node, String... keys) {
    Map<String, Object> current = node;
    for (String key : keys) {
      current = (Map<String, Object>) current.get(key);
    }
    return current;
  }
}

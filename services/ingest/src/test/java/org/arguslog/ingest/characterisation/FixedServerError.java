package org.arguslog.ingest.characterisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.arguslog.ingest.characterisation.support.Reply;

/** The whole answer to an unexpected failure: nothing from the exception may appear in it. */
final class FixedServerError {

  private FixedServerError() {}

  static void assertAnswered(Reply reply, String path) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(500);
    assertThat(reply.contentType()).isEqualTo("application/json");
    Map<String, Object> body = new LinkedHashMap<>(reply.object());
    assertThat(body.remove("timestamp")).isNotNull();
    assertThat(body)
        .isEqualTo(
            Map.of(
                "status", BigDecimal.valueOf(500), "error", "Internal Server Error", "path", path));
  }
}

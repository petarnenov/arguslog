package org.arguslog.api.characterisation.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

/** Exact-shape assertions for the two error body formats the API answers with. */
public final class Replies {

  private static final String PROBLEMS = "https://arguslog.org/problems/";

  private Replies() {}

  /** An RFC 9457 problem document with exactly these fields. */
  public static void assertProblem(
      Reply reply, int status, String slug, String title, String detail, String instance) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(status);
    assertThat(reply.contentType()).isEqualTo("application/problem+json");
    Map<String, Object> expected = new LinkedHashMap<>();
    expected.put("type", PROBLEMS + slug);
    expected.put("title", title);
    expected.put("status", java.math.BigDecimal.valueOf(status));
    expected.put("detail", detail);
    expected.put("instance", instance);
    assertThat(reply.json()).isEqualTo(expected);
  }

  /** The guards' answer for a resource the caller may not see. */
  public static void assertNotFound(Reply reply, long id, String instance) {
    assertProblem(
        reply, 404, "not-found", "Not found", "project " + id + " does not exist", instance);
  }

  /** The framework's default error document: timestamp, status, error, path. */
  public static void assertDefaultError(Reply reply, int status, String error, String path) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(status);
    assertThat(reply.contentType()).isEqualTo("application/json");
    Map<String, Object> body = new LinkedHashMap<>(reply.object());
    assertThat(body.remove("timestamp"))
        .asString()
        .matches("\\d{4}-\\d\\d-\\d\\dT[\\d:.]+\\+00:00");
    assertThat(body)
        .isEqualTo(
            Map.of("status", java.math.BigDecimal.valueOf(status), "error", error, "path", path));
  }

  /** A response with no body at all. */
  public static void assertEmpty(Reply reply, int status) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(status);
    assertThat(reply.body()).isEmpty();
  }
}

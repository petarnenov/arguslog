package org.arguslog.ingest.characterisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.arguslog.ingest.characterisation.support.IngestService;
import org.arguslog.ingest.characterisation.support.Reply;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/** Cross-origin requests that are not preflights. */
class CorsActualRequestTest {

  private static final String ORIGIN = "http://any.customer.test";

  private static IngestService ingest;

  @BeforeAll
  static void start() {
    ingest = IngestService.start();
  }

  @AfterAll
  static void stop() {
    ingest.close();
  }

  @TestFactory
  Stream<DynamicTest> aMethodThePathDoesNotAllowIsRefused() {
    return Stream.of(
            new String[] {"GET", "/api/1/events"},
            new String[] {"DELETE", "/api/1/events"},
            new String[] {"POST", "/actuator/health"},
            new String[] {"DELETE", "/actuator/info"})
        .map(
            request ->
                DynamicTest.dynamicTest(
                    request[0] + " " + request[1],
                    () -> {
                      Reply reply =
                          ingest.http().header("Origin", ORIGIN).send(request[0], request[1], null);

                      assertThat(reply.status()).isEqualTo(403);
                      assertThat(reply.body()).isEqualTo("Invalid CORS request");
                      assertThat(reply.header("access-control-allow-origin")).isNull();
                    }));
  }

  @TestFactory
  Stream<DynamicTest> optionsWithoutARequestedMethodIsNotAPreflight() {
    return Stream.of(new String[] {"/api/1/events", ORIGIN}, new String[] {"/actuator/health", "*"})
        .map(
            path ->
                DynamicTest.dynamicTest(
                    path[0],
                    () -> {
                      Reply reply =
                          ingest.http().header("Origin", ORIGIN).send("OPTIONS", path[0], null);

                      assertThat(reply.status()).isNotEqualTo(403);
                      assertThat(reply.header("access-control-allow-origin")).isEqualTo(path[1]);
                      assertThat(reply.header("access-control-allow-methods")).isNull();
                      assertThat(reply.header("access-control-max-age")).isNull();
                    }));
  }
}

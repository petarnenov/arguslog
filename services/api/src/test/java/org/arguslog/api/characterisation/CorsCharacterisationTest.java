package org.arguslog.api.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.util.stream.Stream;
import org.arguslog.api.characterisation.support.ApiService;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class CorsCharacterisationTest {

  private static final String REFUSED = "http://evil.test";

  private static ApiService api;
  private static Http caller;

  @BeforeAll
  static void start() {
    api = ApiService.start();
    caller = api.as(api.person("alpha"));
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @TestFactory
  Stream<DynamicTest> preflightFromAConfiguredOriginIsAllowedWithCredentials() {
    return Stream.of("http://dashboard.test", "http://landing.test")
        .map(
            value ->
                dynamicTest(
                    value, () -> preflightFromAConfiguredOriginIsAllowedWithCredentials(value)));
  }

  private void preflightFromAConfiguredOriginIsAllowedWithCredentials(String origin) {
    Reply reply = preflight(origin);

    Replies.assertEmpty(reply, 200);
    assertThat(reply.header("access-control-allow-origin")).isEqualTo(origin);
    assertThat(reply.header("access-control-allow-credentials")).isEqualTo("true");
    assertThat(reply.header("access-control-allow-methods")).contains("PATCH");
    assertThat(reply.header("access-control-allow-headers"))
        .isEqualTo("authorization, content-type");
  }

  @Test
  void preflightFromAnotherOriginIsRefused() {
    assertRefused(preflight(REFUSED));
  }

  @Test
  void actualRequestFromAConfiguredOriginCarriesTheCorsHeaders() {
    Reply reply = caller.header("Origin", "http://dashboard.test").get("/api/v1/me");

    assertThat(reply.status()).isEqualTo(200);
    assertAllowed(reply);
  }

  @Test
  void refusedCredentialStillCarriesTheCorsHeaders() {
    Reply reply = api.anonymous().header("Origin", "http://dashboard.test").get("/api/v1/me");

    assertThat(reply.status()).isEqualTo(401);
    assertAllowed(reply);
  }

  @Test
  void actualRequestFromAnotherOriginIsRefusedDespiteAValidCredential() {
    assertRefused(caller.header("Origin", REFUSED).get("/api/v1/me"));
  }

  private static Reply preflight(String origin) {
    return api.anonymous()
        .header("Origin", origin)
        .header("Access-Control-Request-Method", "PATCH")
        .header("Access-Control-Request-Headers", "authorization, content-type")
        .send("OPTIONS", "/api/v1/me", null);
  }

  private static void assertAllowed(Reply reply) {
    assertThat(reply.header("access-control-allow-origin")).isEqualTo("http://dashboard.test");
    assertThat(reply.header("access-control-allow-credentials")).isEqualTo("true");
  }

  private static void assertRefused(Reply reply) {
    assertThat(reply.status()).isEqualTo(403);
    assertThat(reply.body()).isEqualTo("Invalid CORS request");
    assertThat(reply.header("access-control-allow-origin")).isNull();
  }
}

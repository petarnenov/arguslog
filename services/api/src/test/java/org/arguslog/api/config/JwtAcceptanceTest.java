package org.arguslog.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.arguslog.api.auth.application.PatUseCase;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.characterisation.support.TestIssuer;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Which signed tokens are accepted: exact issuer, 60 s of clock skew and the split-horizon JWKS.
 */
class JwtAcceptanceTest {

  private static final Instant NOW = Instant.ofEpochSecond(Instant.now().getEpochSecond());
  private static final String PROTECTED = "/api/v1/me/tokens";

  private static ApiWebServer api;

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(Clock.class);
    when(api.mock(Clock.class).instant()).thenReturn(NOW);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @Test
  void expiryIsToleratedUpToSixtySeconds() {
    assertThat(get(claims(NOW.minusSeconds(60))).status()).isEqualTo(200);
    assertRefused(get(claims(NOW.minusSeconds(61))), "Jwt expired at " + NOW.minusSeconds(61));
  }

  @Test
  void notBeforeIsToleratedUpToSixtySeconds() {
    Map<String, Object> early = claims(NOW.plusSeconds(600));
    early.put("nbf", NOW.plusSeconds(60).getEpochSecond());
    assertThat(get(early).status()).isEqualTo(200);

    early.put("nbf", NOW.plusSeconds(61).getEpochSecond());
    assertRefused(get(early), "Jwt used before " + NOW.plusSeconds(61));
  }

  @Test
  void issuerMustMatchExactly() {
    String issuer = api.issuer().uri();
    for (String other : new String[] {issuer + "/", "http://evil.test/" + issuer, issuer + "x"}) {
      Map<String, Object> claims = claims(NOW.plusSeconds(600));
      claims.put("iss", other);

      assertRefused(get(claims), "The iss claim is not valid");
    }
  }

  @Test
  void keysComeFromTheJwksAddressWhileTheIssuerStaysThePublicOne() {
    String publicIssuer = "https://id.example.test/realms/arguslog";
    try (TestIssuer internal = new TestIssuer();
        ApiWebServer split =
            ApiWebServer.start(
                Map.of(
                    "KEYCLOAK_ISSUER",
                    publicIssuer,
                    "KEYCLOAK_JWKS_URL",
                    internal.uri() + "/.well-known/openid-configuration"))) {
      Map<String, Object> claims =
          internal.claims(UUID.randomUUID(), "split@example.test", Instant.now().plusSeconds(600));
      claims.put("iss", publicIssuer);
      assertThat(split.anonymous().bearer(internal.sign(claims)).get(PROTECTED).status())
          .isEqualTo(200);

      claims.put("iss", internal.uri());
      assertThat(split.anonymous().bearer(internal.sign(claims)).get(PROTECTED).status())
          .isEqualTo(401);
    }
  }

  @Test
  void theJwksAddressMayNameTheKeySetItself() {
    try (TestIssuer keys = new TestIssuer();
        ApiWebServer direct =
            ApiWebServer.start(
                Map.of(
                    "KEYCLOAK_ISSUER", keys.uri(), "KEYCLOAK_JWKS_URL", keys.uri() + "/certs"))) {
      String token = keys.token(UUID.randomUUID(), "direct@example.test", "direct");

      assertThat(direct.anonymous().bearer(token).get(PROTECTED).status()).isEqualTo(200);
    }
  }

  @Test
  void anUnsignedTokenIsRefused() {
    api.resetMocks();
    when(api.mock(Clock.class).instant()).thenReturn(NOW);
    String unsigned = unsigned(claims(NOW.plusSeconds(600)));

    Reply reply = api.anonymous().bearer(unsigned).get(PROTECTED);

    assertThat(reply.status()).as(reply.toString()).isEqualTo(401);
    verifyNoInteractions(api.mock(PatUseCase.class));
  }

  @Test
  void aTokenIsRefusedWithoutErrorDetailWhileTheKeySetIsUnreachable() {
    try (ApiWebServer cutOff =
        ApiWebServer.start(Map.of("KEYCLOAK_JWKS_URL", "http://127.0.0.1:1/certs"))) {
      String token = cutOff.issuer().token(UUID.randomUUID(), "cut-off@example.test", "cut-off");

      Reply reply = cutOff.anonymous().bearer(token).get(PROTECTED);

      assertThat(reply.status()).as(reply.toString()).isEqualTo(401);
      assertThat(reply.body()).isEmpty();
      assertThat(reply.header("www-authenticate")).isEqualTo("Bearer");
      assertThat(reply.headers().map().toString())
          .doesNotContain("127.0.0.1", "Connection refused", "Exception");
      verifyNoInteractions(cutOff.mock(PatUseCase.class));
    }
  }

  private static String unsigned(Map<String, Object> claims) {
    String signed = api.issuer().sign(claims);
    String payload = signed.split("\\.")[1];
    String header =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
    return header + "." + payload + ".";
  }

  private static Map<String, Object> claims(Instant expiresAt) {
    return api.issuer().claims(UUID.randomUUID(), "skew@example.test", expiresAt);
  }

  private static Reply get(Map<String, Object> claims) {
    return api.anonymous().bearer(api.issuer().sign(claims)).get(PROTECTED);
  }

  private static void assertRefused(Reply reply, String reason) {
    assertThat(reply.status()).isEqualTo(401);
    assertThat(reply.header("www-authenticate"))
        .startsWith("Bearer error=\"invalid_token\"")
        .contains("decode the Jwt: " + reason + "\"");
  }
}

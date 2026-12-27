package org.arguslog.api.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Stream;
import org.arguslog.api.characterisation.support.ApiService;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class AuthenticationCharacterisationTest {

  private static final String DECODE_FAILURE =
      "Bearer error=\"invalid_token\", error_description=\"An error occurred while attempting to"
          + " decode the Jwt: %s\", error_uri=\"https://tools.ietf.org/html/rfc6750#section-3.1\"";

  private static ApiService api;
  private static Person person;

  @BeforeAll
  static void start() {
    api = ApiService.start();
    person = api.person("alpha");
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @Test
  void requestWithoutCredentialGetsBareBearerChallenge() {
    assertChallenge(api.anonymous().get("/api/v1/me"), "Bearer");
  }

  @Test
  void basicCredentialIsAnsweredLikeNoCredential() {
    Http basic = api.anonymous().header("Authorization", "Basic Zm9vOmJhcg==");

    assertChallenge(basic.get("/api/v1/me"), "Bearer");
  }

  @Test
  void malformedJwtIsRefusedWithTheDecodeError() {
    assertChallenge(
        api.anonymous().bearer("abc").get("/api/v1/me"),
        DECODE_FAILURE.formatted("Malformed token"));
  }

  @Test
  void jwtOfAnotherIssuerIsRefused() {
    Map<String, Object> claims = claimsExpiring(Instant.now().plusSeconds(600));
    claims.put("iss", "http://localhost:1/realms/other");

    assertChallenge(
        getMe(api.issuer().sign(claims)), DECODE_FAILURE.formatted("The iss claim is not valid"));
  }

  @Test
  void expiredJwtIsRefusedNamingTheExpiry() {
    Instant expiredAt = Instant.ofEpochSecond(Instant.now().getEpochSecond() - 3600);

    assertChallenge(
        getMe(api.issuer().sign(claimsExpiring(expiredAt))),
        DECODE_FAILURE.formatted("Jwt expired at " + expiredAt));
  }

  @Test
  void jwtSignedWithAnUnknownKeyIsRefused() {
    String token = api.issuer().signWithUnknownKey(claimsExpiring(Instant.now().plusSeconds(600)));

    assertChallenge(
        getMe(token), DECODE_FAILURE.formatted("Signed JWT rejected: Invalid signature"));
  }

  @TestFactory
  Stream<DynamicTest> healthIsPublic() {
    return Stream.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")
        .map(value -> dynamicTest(value, () -> healthIsPublic(value)));
  }

  private void healthIsPublic(String path) {
    Reply reply = api.anonymous().get(path);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.contentType()).isEqualTo("application/vnd.spring-boot.actuator.v3+json");
    assertThat(reply.object().get("status")).isEqualTo("UP");
  }

  @TestFactory
  Stream<DynamicTest> catalogueAndDocumentationPathsArePublic() {
    return Stream.of("/api/v1/info", "/api/v1/platforms", "/v3/api-docs", "/swagger-ui/index.html")
        .map(value -> dynamicTest(value, () -> catalogueAndDocumentationPathsArePublic(value)));
  }

  private void catalogueAndDocumentationPathsArePublic(String path) {
    assertThat(api.anonymous().get(path).status()).isEqualTo(200);
  }

  @Test
  void swaggerUiRootRedirectsAnonymousCallersToItsIndex() {
    Reply reply = api.anonymous().get("/swagger-ui");

    assertThat(reply.status()).isEqualTo(302);
    assertThat(reply.header("location")).isEqualTo("/swagger-ui/index.html");
  }

  @TestFactory
  Stream<DynamicTest> pathsWithoutHandlerChallengeAnonymousCallersEvenWhenPermitted() {
    return Stream.of(
            "/api/v1/billing/plans", "/api/v1/webhooks/stripe", "/v3/api-docs/unknown", "/nope")
        .map(
            value ->
                dynamicTest(
                    value,
                    () -> pathsWithoutHandlerChallengeAnonymousCallersEvenWhenPermitted(value)));
  }

  private void pathsWithoutHandlerChallengeAnonymousCallersEvenWhenPermitted(String path) {
    assertChallenge(api.anonymous().get(path), "Bearer");
  }

  @TestFactory
  Stream<DynamicTest> otherActuatorPathsRequireAuthentication() {
    return Stream.of("/actuator", "/actuator/info", "/actuator/metrics", "/actuator/prometheus")
        .map(value -> dynamicTest(value, () -> otherActuatorPathsRequireAuthentication(value)));
  }

  private void otherActuatorPathsRequireAuthentication(String path) {
    assertChallenge(api.anonymous().get(path), "Bearer");
  }

  @Test
  void authenticatedCallerReadsActuatorInfo() {
    Reply reply = api.as(person).get("/actuator/info");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.object()).isEmpty();
  }

  @Test
  void prometheusIsNotExposedEvenToAuthenticatedCallers() {
    Replies.assertDefaultError(
        api.as(person).get("/actuator/prometheus"), 404, "Not Found", "/actuator/prometheus");
  }

  private static Map<String, Object> claimsExpiring(Instant expiresAt) {
    return api.issuer().claims(person.id(), person.email(), expiresAt);
  }

  private static Reply getMe(String token) {
    return api.anonymous().bearer(token).get("/api/v1/me");
  }

  private static void assertChallenge(Reply reply, String challenge) {
    Replies.assertEmpty(reply, 401);
    assertThat(reply.header("www-authenticate")).isEqualTo(challenge);
  }
}

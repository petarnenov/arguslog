package org.arguslog.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;
import org.arguslog.api.application.OrgUseCase;
import org.arguslog.api.application.port.UserRepository;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SecurityFilterChainIntegrationTest {

  private static final String DECODE_FAILURE =
      "Bearer error=\"invalid_token\", error_description=\"An error occurred while attempting to"
          + " decode the Jwt: Malformed token\","
          + " error_uri=\"https://tools.ietf.org/html/rfc6750#section-3.1\"";
  private static final String UNKNOWN_PAT = "arglog_pat_AAAAAAAA_" + "a".repeat(48);

  private static ApiWebServer api;

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(OrgUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
  }

  @Test
  void validPatAuthenticatesItsOwner() {
    UUID owner = UUID.randomUUID();

    Reply reply = api.asToken(owner).get("/api/v1/orgs");

    assertThat(reply.status()).isEqualTo(200);
    verify(api.mock(OrgUseCase.class)).listForUser(owner);
    verifyNoInteractions(api.mock(UserRepository.class));
  }

  @Test
  void invalidPatIs401WithTheBareChallenge() {
    Reply reply = api.anonymous().bearer(UNKNOWN_PAT).get("/api/v1/orgs");

    Replies.assertEmpty(reply, 401);
    assertThat(reply.header("www-authenticate")).isEqualTo("Bearer");
    verifyNoInteractions(api.mock(OrgUseCase.class));
  }

  @Test
  void bearerWithoutThePatPrefixIsDecodedAsJwt() {
    Reply reply = api.anonymous().bearer("abc.def.ghi").get("/api/v1/orgs");

    Replies.assertEmpty(reply, 401);
    assertThat(reply.header("www-authenticate")).isEqualTo(DECODE_FAILURE);
  }

  @Test
  void invalidPatOnAPublicPathIsServedAnonymously() {
    assertThat(api.anonymous().bearer(UNKNOWN_PAT).get("/api/v1/info").status()).isEqualTo(200);
  }

  @Test
  void theDocumentThatSwaggerUiLoadsIsPublic() {
    assertThat(api.anonymous().get("/swagger/openapi.json").status()).isEqualTo(200);
  }

  @Test
  void theServersOwnOriginIsNotACrossOriginRequest() {
    Http caller = api.anonymous();
    String ownOrigin = caller.base().toString();

    assertThat(caller.header("Origin", ownOrigin).get("/api/v1/info").status()).isEqualTo(200);
  }

  @Test
  void malformedJwtOnAPublicPathIsStillRefused() {
    Reply reply = api.anonymous().bearer("abc").get("/api/v1/info");

    Replies.assertEmpty(reply, 401);
    assertThat(reply.header("www-authenticate")).isEqualTo(DECODE_FAILURE);
  }
}

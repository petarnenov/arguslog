package org.arguslog.api.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.arguslog.api.application.DsnUseCase;
import org.arguslog.api.application.DsnUseCase.DsnAlreadyRevokedException;
import org.arguslog.api.application.DsnUseCase.DsnNotFoundException;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.domain.Dsn;
import org.arguslog.api.security.domain.PatScope;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DsnControllerTest {

  private static final long PROJECT_ID = 9L;
  private static final long ORG_ID = 1L;
  private static final String ROUTE = "/api/v1/projects/9/keys";
  private static final String FRESH_DSN = "arguslog://FRESHKEY@localhost:8080/api/9";

  private static ApiWebServer api;
  private static DsnUseCase keys;

  private final Person member = ApiWebServer.person("member");

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(DsnUseCase.class);
    keys = api.mock(DsnUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    grantMembership(api);
  }

  @Test
  void listReturnsSummariesWithoutTheFullDsnString() {
    when(keys.list(PROJECT_ID))
        .thenReturn(
            List.of(
                key(101, "PUBKEY1", true, "2026-05-01T00:00:00Z"),
                key(100, "PUBKEY0", true, "2026-04-01T00:00:00Z")));

    Reply reply = api.as(member).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects()).hasSize(2);
    assertThat(reply.objects().get(0))
        .containsEntry("id", BigDecimal.valueOf(101))
        .containsEntry("dsnPublic", "PUBKEY1")
        .containsEntry("active", true);
    // The full DSN string is intentionally absent: only POST returns it.
    assertThat(reply.objects()).allSatisfy(row -> assertThat(row).doesNotContainKey("dsn"));
    // Revoked rows must not reach SDK-facing surfaces by accident.
    verify(keys).list(PROJECT_ID);
    verifyNoMoreInteractions(keys);
  }

  @Test
  void listWithIncludeRevokedReturnsActiveAndRevokedRows() {
    when(keys.listAll(PROJECT_ID))
        .thenReturn(
            List.of(
                key(101, "ACTIVE", true, "2026-05-01T00:00:00Z"),
                key(100, "REVOKED", false, "2026-04-01T00:00:00Z")));

    Reply reply = api.as(member).get(ROUTE + "?includeRevoked=true");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects()).extracting(row -> row.get("active")).containsExactly(true, false);
    verify(keys).listAll(PROJECT_ID);
  }

  @Test
  void createReturnsTheFullDsnStringExactlyOnce() {
    stubCreate();

    Reply reply = api.as(member).send("POST", ROUTE, null);

    assertThat(reply.status()).isEqualTo(201);
    assertThat(reply.header("location")).isEqualTo("101");
    assertThat(reply.object())
        .containsEntry("id", BigDecimal.valueOf(101))
        .containsEntry("dsnPublic", "FRESHKEY")
        .containsEntry("dsn", FRESH_DSN);
  }

  @Test
  void forwardedHeadersOfAProxyDoNotChangeTheDsn() {
    stubCreate();

    Reply reply =
        api.as(member)
            .header("X-Forwarded-Proto", "https")
            .header("X-Forwarded-Host", "proxy.example.test")
            .send("POST", ROUTE, null);

    assertThat(reply.object()).containsEntry("dsn", FRESH_DSN);
  }

  @Test
  void theDsnNamesTheConfiguredPublicIngestHost() {
    Map<String, String> environment = Map.of("INGEST_PUBLIC_HOST", "https://ingest.example.test");
    try (ApiWebServer configured = ApiWebServer.start(environment, DsnUseCase.class)) {
      grantMembership(configured);
      when(configured.mock(DsnUseCase.class).create(PROJECT_ID))
          .thenReturn(key(101, "FRESHKEY", true, "2026-05-08T00:00:00Z"));

      Reply reply = configured.as(member).send("POST", ROUTE, null);

      assertThat(reply.object())
          .containsEntry("dsn", "arguslog://FRESHKEY@ingest.example.test/api/9");
    }
  }

  @Test
  void aRequestFromTheServersOwnOriginCreatesAKey() {
    stubCreate();
    Http caller = api.as(member);

    Reply reply = caller.header("Origin", caller.base().toString()).send("POST", ROUTE, null);

    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
  }

  @Test
  void createWithATokenLackingProjectsWriteIsForbidden() {
    Reply reply = api.asToken(member.id(), PatScope.PROJECTS_READ).send("POST", ROUTE, null);

    assertThat(reply.status()).isEqualTo(403);
    verifyNoInteractions(keys);
  }

  @Test
  void revokeReturnsNoContentAndDelegatesToTheUseCase() {
    when(keys.revoke(PROJECT_ID, 101L))
        .thenReturn(key(101, "PUBKEY1", false, "2026-05-01T00:00:00Z"));

    Reply reply = api.as(member).delete(ROUTE + "/101");

    Replies.assertEmpty(reply, 204);
    verify(keys).revoke(PROJECT_ID, 101L);
  }

  @Test
  void revokeReturns404ProblemWhenKeyMissing() {
    DsnNotFoundException missing = new DsnNotFoundException(PROJECT_ID, 999L);
    doThrow(missing).when(keys).revoke(PROJECT_ID, 999L);

    Reply reply = api.as(member).delete(ROUTE + "/999");

    Replies.assertProblem(
        reply, 404, "dsn-not-found", "DSN not found", missing.getMessage(), ROUTE + "/999");
  }

  @Test
  void revokeReturns409ProblemWhenAlreadyRevoked() {
    DsnAlreadyRevokedException revoked = new DsnAlreadyRevokedException(101L);
    doThrow(revoked).when(keys).revoke(PROJECT_ID, 101L);

    Reply reply = api.as(member).delete(ROUTE + "/101");

    Replies.assertProblem(
        reply,
        409,
        "dsn-already-revoked",
        "DSN already revoked",
        revoked.getMessage(),
        ROUTE + "/101");
  }

  private void grantMembership(ApiWebServer server) {
    server.ownProject(PROJECT_ID, ORG_ID);
    server.joinOrganization(member.id(), ORG_ID);
  }

  private static void stubCreate() {
    when(keys.create(PROJECT_ID)).thenReturn(key(101, "FRESHKEY", true, "2026-05-08T00:00:00Z"));
  }

  private static Dsn key(long id, String publicKey, boolean active, String createdAt) {
    return new Dsn(id, PROJECT_ID, publicKey, active, Instant.parse(createdAt));
  }
}

package org.arguslog.api.auth.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.arguslog.api.auth.application.PatUseCase;
import org.arguslog.api.auth.domain.PersonalAccessToken;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.security.domain.PatScope;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MeTokensControllerTest {

  private static final String ROUTE = "/api/v1/me/tokens";
  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
  private static final String PLAINTEXT = "arglog_pat_ABCDEFGH_" + "x".repeat(48);

  private static ApiWebServer api;
  private static PatUseCase tokens;

  private final Person user = ApiWebServer.person("owner");

  @BeforeAll
  static void start() {
    api = ApiWebServer.start();
    tokens = api.mock(PatUseCase.class);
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
  void postReturnsPlaintextOnceWithCreatedRow() {
    when(tokens.create(eq(user.id()), eq("ci-bot"), isNull(), isNull()))
        .thenReturn(new PatUseCase.Issued(stored(7, null), PLAINTEXT));

    Reply reply = api.as(user).post(ROUTE, "{\"name\":\"ci-bot\"}");

    assertThat(reply.status()).isEqualTo(201);
    assertThat(reply.header("location")).isEqualTo("7");
    assertThat(reply.object())
        .containsEntry("id", BigDecimal.valueOf(7))
        .containsEntry("prefix", "ABCDEFGH")
        .containsEntry("token", PLAINTEXT);
  }

  @Test
  void postWithScopesPlumbsThemThroughAndEchoesOnResponse() {
    Set<PatScope> scopes = Set.of(PatScope.RELEASES_WRITE, PatScope.SOURCEMAPS_WRITE);
    when(tokens.create(eq(user.id()), eq("ci-bot"), isNull(), eq(scopes)))
        .thenReturn(new PatUseCase.Issued(stored(8, scopes), PLAINTEXT));

    Reply reply =
        api.as(user)
            .post(
                ROUTE,
                "{\"name\":\"ci-bot\",\"scopes\":[\"releases:write\",\"sourcemaps:write\"]}");

    assertThat(reply.status()).isEqualTo(201);
    assertThat(reply.object().get("scopes"))
        .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
        .containsExactlyInAnyOrder("releases:write", "sourcemaps:write");
  }

  @Test
  void postWithUnknownScopeReturns400() {
    Reply reply = api.as(user).post(ROUTE, "{\"name\":\"ci-bot\",\"scopes\":[\"galaxy:nuke\"]}");

    assertThat(reply.status()).isEqualTo(400);
    assertThat(reply.contentType()).isEqualTo("application/problem+json");
    assertThat(reply.object().get("detail")).asString().startsWith("Unknown scope");
    verify(tokens, never()).create(any(), any(), any(), any());
  }

  @Test
  void getListOmitsTheTokenField() {
    when(tokens.list(user.id())).thenReturn(List.of(stored(7, null)));

    Reply reply = api.as(user).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    Map<String, Object> row = reply.objects().getFirst();
    assertThat(row)
        .containsEntry("id", BigDecimal.valueOf(7))
        .containsEntry("prefix", "ABCDEFGH")
        .doesNotContainKey("token");
  }

  @Test
  void deleteReturns204WhenRevoked() {
    when(tokens.revoke(user.id(), 7)).thenReturn(true);

    assertThat(api.as(user).delete(ROUTE + "/7").status()).isEqualTo(204);
    verify(tokens).revoke(user.id(), 7);
  }

  @Test
  void deleteReturns404WhenMissing() {
    assertThat(api.as(user).delete(ROUTE + "/999").status()).isEqualTo(404);
    verify(tokens).revoke(user.id(), 999);
  }

  @Test
  void blankNameReturns400ProblemJson() {
    when(tokens.create(eq(user.id()), eq(""), any(), any()))
        .thenThrow(new PatUseCase.InvalidPatException("name is required"));

    Reply reply = api.as(user).post(ROUTE, "{\"name\":\"\"}");

    assertThat(reply.status()).isEqualTo(400);
    assertThat(reply.contentType()).isEqualTo("application/problem+json");
    assertThat(reply.object().get("title")).asString().startsWith("Invalid");
  }

  @Test
  void postWithPatAuthIs403() {
    Reply reply = api.asToken(user.id()).post(ROUTE, "{\"name\":\"chained\"}");

    Replies.assertEmpty(reply, 403);
    verify(tokens, never()).create(any(), any(), any(), any());
  }

  @Test
  void deleteWithPatAuthIs403() {
    Reply reply = api.asToken(user.id()).delete(ROUTE + "/7");

    Replies.assertEmpty(reply, 403);
    verify(tokens, never()).revoke(any(), eq(7L));
  }

  private PersonalAccessToken stored(long id, Set<PatScope> scopes) {
    return new PersonalAccessToken(id, user.id(), "ci-bot", "ABCDEFGH", null, null, NOW, scopes);
  }
}

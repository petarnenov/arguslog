package org.arguslog.api.slack.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.arguslog.api.application.port.OrgWriteRepository;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.domain.Org;
import org.arguslog.api.slack.application.SlackInstallStateCodec;
import org.arguslog.api.slack.application.SlackOAuthService;
import org.arguslog.api.slack.application.port.SlackWorkspaceWriteRepository;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The state codec is mocked so a fixed token round-trips; its crypto has its own test. */
class SlackInstallControllerTest {

  private static final String CALLBACK = "/api/v1/slack/oauth/callback";
  private static final String REDIRECT_URI = "http://localhost:8081/api/v1/slack/oauth/callback";
  private static final String INSTALL = "/api/v1/orgs/42/integrations/slack/oauth/install";
  private static final String NOT_CONFIGURED =
      "Slack OAuth is not configured on this Arguslog instance.";

  private static ApiWebServer api;
  private static SlackInstallStateCodec codec;
  private static SlackOAuthService oauth;
  private static SlackWorkspaceWriteRepository workspaces;
  private static OrgWriteRepository orgs;

  private Person member;

  @BeforeAll
  static void start() {
    api =
        ApiWebServer.start(
            Map.of(
                "SLACK_CLIENT_ID", "client-abc",
                "SLACK_CLIENT_SECRET", "secret-xyz",
                "SLACK_OAUTH_STATE_SECRET", "state-sec"),
            SlackInstallStateCodec.class,
            SlackOAuthService.class,
            SlackWorkspaceWriteRepository.class,
            OrgWriteRepository.class);
    codec = api.mock(SlackInstallStateCodec.class);
    oauth = api.mock(SlackOAuthService.class);
    workspaces = api.mock(SlackWorkspaceWriteRepository.class);
    orgs = api.mock(OrgWriteRepository.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    member = ApiWebServer.person("member");
    api.joinOrganization(member.id(), 42);
    when(orgs.findById(42L))
        .thenReturn(Optional.of(new Org(42L, "acme", "Acme", "free", Instant.EPOCH)));
  }

  @Test
  void installReturnsAuthorizeUrlAsJson() {
    when(codec.encode(42L, member.id())).thenReturn("opaque-state-token");
    when(oauth.buildAuthorizeUrl("opaque-state-token", REDIRECT_URI))
        .thenReturn("https://slack.com/oauth/v2/authorize?state=opaque-state-token");

    Reply reply = api.as(member).get(INSTALL);

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.contentType()).isEqualTo("application/json");
    assertThat(reply.object())
        .isEqualTo(
            Map.of(
                "authorizeUrl", "https://slack.com/oauth/v2/authorize?state=opaque-state-token"));
  }

  @Test
  void unconfiguredInstanceAnswers503OnBothRoutes() {
    try (ApiWebServer unconfigured =
        ApiWebServer.start(
            SlackInstallStateCodec.class,
            SlackOAuthService.class,
            SlackWorkspaceWriteRepository.class,
            OrgWriteRepository.class)) {
      unconfigured.joinOrganization(member.id(), 42);

      Reply install = unconfigured.as(member).get(INSTALL);
      Reply callback = unconfigured.anonymous().get(CALLBACK + "?code=c&state=s");

      assertThat(install.status()).as(install.body()).isEqualTo(503);
      assertThat(install.contentType()).isEqualTo("application/json");
      assertThat(install.body()).isEqualTo(NOT_CONFIGURED);
      assertPlainText(callback, 503, NOT_CONFIGURED);
      verifyNoInteractions(unconfigured.mock(SlackOAuthService.class));
    }
  }

  @Test
  void callbackWithGoodStateAndCodeUpsertsAndRedirectsToDashboard() {
    when(codec.decode("good-state")).thenReturn(SlackInstallStateCodec.Result.ok(42L, member.id()));
    when(oauth.exchangeCode("the-code", REDIRECT_URI))
        .thenReturn(
            new SlackOAuthService.Result.Success(
                "T123",
                "Acme",
                "xoxb-x",
                "U42",
                "https://hooks.slack.com/services/T/B/X",
                "#alerts"));

    Reply reply = callback("?code=the-code&state=good-state");

    assertRedirect(reply, "http://localhost:5173/orgs/acme/integrations/slack?installed=Acme");
    verify(workspaces)
        .upsert(
            "T123",
            "Acme",
            "xoxb-x",
            42L,
            null,
            member.id(),
            "https://hooks.slack.com/services/T/B/X",
            "#alerts");
  }

  @Test
  void callbackWithBlankTeamNameFallsBackToTeamIdForDisplay() {
    when(codec.decode("good-state")).thenReturn(SlackInstallStateCodec.Result.ok(42L, member.id()));
    when(oauth.exchangeCode(any(), any()))
        .thenReturn(new SlackOAuthService.Result.Success("T999", "", "xoxb-y", "U42", null, null));

    Reply reply = callback("?code=c&state=good-state");

    assertThat(reply.status()).as(reply.body()).isEqualTo(302);
    verify(workspaces).upsert("T999", "T999", "xoxb-y", 42L, null, member.id(), null, null);
  }

  @Test
  void callbackWithBadStateReturns401WithoutHittingSlack() {
    when(codec.decode("bad-state")).thenReturn(SlackInstallStateCodec.Result.invalid("expired"));

    Reply reply = callback("?code=c&state=bad-state");

    assertPlainText(reply, 401, "bad state");
    verifyNoInteractions(oauth, workspaces);
  }

  @Test
  void callbackWithSlackErrorParamRedirectsToDashboardWithErrorFlag() {
    Reply reply = callback("?error=access_denied");

    assertRedirect(reply, "http://localhost:5173/?error=access_denied");
    verify(codec, never()).decode(any());
  }

  @Test
  void slackErrorWithAReadableStateLandsOnTheOrganizationPage() {
    when(codec.decode("good-state")).thenReturn(SlackInstallStateCodec.Result.ok(42L, member.id()));
    when(codec.decode("stale")).thenReturn(SlackInstallStateCodec.Result.invalid("expired"));

    assertRedirect(
        callback("?error=access_denied&state=good-state"),
        "http://localhost:5173/orgs/acme/integrations/slack?error=access_denied");
    assertRedirect(
        callback("?error=access_denied&state=stale"), "http://localhost:5173/?error=access_denied");
    assertRedirect(
        callback("?error=access_denied&state="), "http://localhost:5173/?error=access_denied");
    verifyNoInteractions(oauth, workspaces);
  }

  @Test
  void callbackMissingCodeIs400() {
    for (String query :
        new String[] {"?state=x", "?code=c", "?code=&state=x", "?code=c&state=", "", "?error="}) {
      assertPlainText(callback(query), 400, "missing code or state");
    }

    verifyNoInteractions(oauth, workspaces);
  }

  @Test
  void callbackWithFailedExchangeRedirectsWithError() {
    when(codec.decode("good-state")).thenReturn(SlackInstallStateCodec.Result.ok(42L, member.id()));
    when(oauth.exchangeCode(any(), any()))
        .thenReturn(new SlackOAuthService.Result.Failure("invalid_code"));

    Reply reply = callback("?code=c&state=good-state");

    assertRedirect(
        reply,
        "http://localhost:5173/orgs/acme/integrations/slack?error=token_exchange_invalid_code");
    verify(workspaces, never()).upsert(any(), any(), any(), anyLong(), any(), any(), any(), any());
  }

  @Test
  void redirectFallsBackToTheDashboardRootWhenTheOrganizationIsGone() {
    when(codec.decode("good-state")).thenReturn(SlackInstallStateCodec.Result.ok(43L, member.id()));
    when(oauth.exchangeCode(any(), any()))
        .thenReturn(new SlackOAuthService.Result.Failure("invalid_code"));

    assertRedirect(
        callback("?code=c&state=good-state"),
        "http://localhost:5173/?error=token_exchange_invalid_code");
  }

  private static Reply callback(String query) {
    return api.anonymous().get(CALLBACK + query);
  }

  private static void assertRedirect(Reply reply, String location) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(302);
    assertThat(reply.header("location")).isEqualTo(location);
  }

  private static void assertPlainText(Reply reply, int status, String body) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(status);
    assertThat(reply.contentType()).isEqualTo("text/plain;charset=UTF-8");
    assertThat(reply.body()).isEqualTo(body);
  }
}

package org.arguslog.api.slack.adapter.in.web;

import static org.arguslog.api.characterisation.support.Replies.assertEmpty;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import java.util.List;
import java.util.Map;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.slack.application.SlackCommand;
import org.arguslog.api.slack.application.SlackCommandDispatcher;
import org.arguslog.api.slack.application.SlackReply;
import org.arguslog.api.slack.application.SlackSigningVerifier;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SlackControllerTest {

  private static final String PATH = "/api/v1/slack/commands";

  private static ApiWebServer api;
  private static SlackSigningVerifier verifier;
  private static SlackCommandDispatcher dispatcher;

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(SlackSigningVerifier.class, SlackCommandDispatcher.class);
    verifier = api.mock(SlackSigningVerifier.class);
    dispatcher = api.mock(SlackCommandDispatcher.class);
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
  void rejectedWith401WhenSignatureFails() {
    Reply reply = post("v0=deadbeef", "team_id=T123&command=%2Farguslog&text=help");

    assertEmpty(reply, 401);
    verifyNoInteractions(dispatcher);
  }

  @Test
  void validSignatureDispatchesAndReturnsBlockKit() {
    when(verifier.verify(any(), any(), any())).thenReturn(true);
    when(dispatcher.dispatch(any())).thenReturn(SlackReply.ephemeralText("hello from Arguslog"));

    Reply reply = post("v0=goodsig", "team_id=T123&command=%2Farguslog&text=help");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.contentType()).isEqualTo("application/json");
    assertThat(reply.object())
        .containsEntry("response_type", "ephemeral")
        .containsEntry("text", "hello from Arguslog");
  }

  @Test
  void inChannelReplyCarriesItsBlocks() {
    when(verifier.verify(any(), any(), any())).thenReturn(true);
    when(dispatcher.dispatch(any()))
        .thenReturn(SlackReply.inChannel("Resolved", List.of(Map.of("type", "divider"))));

    Reply reply = post("v0=goodsig", "team_id=T123&text=resolve+1");

    assertThat(reply.object())
        .containsEntry("response_type", "in_channel")
        .containsEntry("blocks", List.of(Map.of("type", "divider")));
  }

  @Test
  void formFieldsArrivePreParsedAtTheDispatcher() {
    when(verifier.verify(any(), any(), any())).thenReturn(true);
    when(dispatcher.dispatch(any())).thenReturn(SlackReply.ephemeralText("ok"));

    Reply reply =
        post(
            "v0=goodsig",
            "team_id=T123&team_domain=acme&channel_id=C9&user_id=U42&command=%2Farguslog"
                + "&text=resolve%20987"
                + "&response_url=https%3A%2F%2Fhooks.slack.com%2Fcommands%2Fxyz");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    verify(dispatcher)
        .dispatch(
            new SlackCommand(
                "T123",
                "acme",
                "C9",
                "U42",
                "/arguslog",
                "resolve 987",
                "https://hooks.slack.com/commands/xyz"));
  }

  @Test
  void missingFieldsAreEmptyAndAPairWithoutAValueIsIgnored() {
    when(verifier.verify(any(), any(), any())).thenReturn(true);
    when(dispatcher.dispatch(any())).thenReturn(SlackReply.ephemeralText("ok"));

    Reply reply = post("v0=goodsig", "junk&team_id=T123");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    verify(dispatcher).dispatch(new SlackCommand("T123", "", "", "", "", "", ""));
  }

  @Test
  void requestTheFilterDidNotVerifyIs401() {
    SlackCommandDispatcher untouched = mock(SlackCommandDispatcher.class);

    var response = new SlackController(untouched).commands(HttpRequest.POST(PATH, "text=help"));

    assertThat((Object) response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
    verifyNoInteractions(untouched);
  }

  private static Reply post(String signature, String body) {
    return api.anonymous()
        .header("Content-Type", "application/x-www-form-urlencoded")
        .header("X-Slack-Request-Timestamp", "1717000000")
        .header("X-Slack-Signature", signature)
        .send("POST", PATH, body);
  }
}

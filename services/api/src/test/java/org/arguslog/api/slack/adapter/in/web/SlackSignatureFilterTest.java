package org.arguslog.api.slack.adapter.in.web;

import static org.arguslog.api.characterisation.support.Replies.assertEmpty;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micronaut.http.HttpRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.characterisation.support.SlackSigner;
import org.arguslog.api.slack.application.SlackCommandDispatcher;
import org.arguslog.api.slack.application.SlackReply;
import org.arguslog.api.slack.application.port.SlackWorkspaceRepository;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class SlackSignatureFilterTest {

  private static final String SECRET = "test-signing-secret";
  private static final String COMMANDS = "/api/v1/slack/commands";
  private static final String INTERACTIVITY = "/api/v1/slack/interactivity";
  private static final String FORM = "application/x-www-form-urlencoded";
  private static final SlackSigner SIGNER = new SlackSigner(SECRET);

  private static ApiWebServer api;
  private static SlackCommandDispatcher dispatcher;
  private static SlackWorkspaceRepository workspaces;

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

  @BeforeAll
  static void start() {
    api =
        ApiWebServer.start(
            Map.of("SLACK_SIGNING_SECRET", SECRET),
            SlackCommandDispatcher.class,
            SlackWorkspaceRepository.class);
    dispatcher = api.mock(SlackCommandDispatcher.class);
    workspaces = api.mock(SlackWorkspaceRepository.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    when(dispatcher.dispatch(any())).thenReturn(SlackReply.ephemeralText("ok"));
    logs.start();
    filterLogger().addAppender(logs);
  }

  @AfterEach
  void detachAppender() {
    filterLogger().detachAppender(logs);
  }

  @Test
  void signedCommandReachesTheDispatcherWithTheSignedText() {
    String body = "team_id=T123&text=a+b%20c%C3%A9";

    Reply reply = SIGNER.signed(api.anonymous(), body).send("POST", COMMANDS, body);

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    verify(dispatcher).dispatch(argThat(command -> "a b cé".equals(command.text())));
  }

  @Test
  void signedInteractivityPayloadReachesTheController() {
    String body = "payload=%7B%22team%22%3A%7B%22id%22%3A%22T9%22%7D%7D";

    Reply reply = SIGNER.signed(api.anonymous(), body).send("POST", INTERACTIVITY, body);

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    verify(workspaces).findActiveByTeamId("T9");
  }

  @Test
  void signatureOfAnEquivalentButDifferentEncodingIsRefused() {
    Reply reply = SIGNER.signed(api.anonymous(), "text=a+b").send("POST", COMMANDS, "text=a%20b");

    assertEmpty(reply, 401);
    verifyNoInteractions(dispatcher);
  }

  @Test
  void signatureIsCheckedOnBytesThatAreNotValidUtf8() throws Exception {
    byte[] body = {'t', 'e', 'x', 't', '=', (byte) 0xC3, (byte) 0x28};
    String timestamp = Long.toString(Instant.now().getEpochSecond());
    var request =
        java.net.http.HttpRequest.newBuilder(uri(COMMANDS))
            .header("Content-Type", FORM)
            .header("X-Slack-Request-Timestamp", timestamp)
            .header("X-Slack-Signature", signature(timestamp, body))
            .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(body))
            .build();

    try (HttpClient client = HttpClient.newHttpClient()) {
      var response = client.send(request, HttpResponse.BodyHandlers.ofString());

      assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }
  }

  @Test
  void signedEmptyBodyIsAccepted() {
    Reply reply = SIGNER.signed(api.anonymous(), "").send("POST", COMMANDS, null);

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
  }

  @Test
  void rejectedCommandLogsOnlyASignaturePrefix() {
    Reply reply =
        api.anonymous()
            .header("Content-Type", FORM)
            .header("X-Slack-Request-Timestamp", "1717000000")
            .header("X-Slack-Signature", "v0=deadbeefcafebabe")
            .send("POST", COMMANDS, "text=help");

    assertEmpty(reply, 401);
    assertThat(loggedText())
        .contains("timestamp=1717000000", "signature_prefix=v0=deadb)")
        .doesNotContain("deadbeefcafebabe");
  }

  @Test
  void unsignedRequestsAreRefusedOnBothRoutes() {
    for (String path : new String[] {COMMANDS, INTERACTIVITY}) {
      assertEmpty(api.anonymous().header("Content-Type", FORM).send("POST", path, "a=b"), 401);
    }

    assertThat(loggedText())
        .contains("signature_prefix=null", "interactivity payload with bad signature");
    verifyNoInteractions(dispatcher, workspaces);
  }

  /*
   * Routing refusals are asserted with a signed-in caller: an anonymous one gets the 401 challenge
   * instead (AuthenticationCharacterisationTest).
   */
  @Test
  void leavesGetRequestsAlone() {
    Reply reply = signedIn().get(COMMANDS);

    assertThat(logs.list).isEmpty();
    assertThat(reply.status()).as(reply.body()).isEqualTo(405);
  }

  @Test
  void wrongContentTypeIs415BeforeTheSignatureIsChecked() {
    Reply reply = signedIn().post(COMMANDS, "{}");

    assertThat(logs.list).isEmpty();
    assertThat(reply.status()).as(reply.body()).isEqualTo(415);
  }

  @Test
  void unknownPathsAre404BeforeTheSignatureIsChecked() {
    Http form = signedIn().header("Content-Type", FORM);

    for (String path : new String[] {COMMANDS + "/", INTERACTIVITY + "/", "/api/v1/slack/other"}) {
      Reply reply = form.send("POST", path, "a=b");

      assertThat(logs.list).as(path).isEmpty();
      assertThat(reply.status()).as(path + " " + reply.body()).isEqualTo(404);
    }
  }

  @Test
  void leavesNonSlackPostsAlone() {
    Person member = ApiWebServer.person("member");
    api.joinOrganization(member.id(), 1);

    Reply reply = api.as(member).post("/api/v1/orgs/1/integrations/slack/workspaces", "{}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(400);
    assertThat(logs.list).isEmpty();
  }

  /*
   * The api this replaces answered 415 to a form sent without a Content-Type: a missing type did
   * not match the form-only route.
   */
  @Test
  void formWithoutContentTypeIsUnsupported() {
    String timestamp = Long.toString(Instant.now().getEpochSecond());

    Reply reply =
        signedIn()
            .header("X-Slack-Request-Timestamp", timestamp)
            .header("X-Slack-Signature", SIGNER.signature(timestamp, "text=help"))
            .send("POST", COMMANDS, "text=help");

    assertThat(reply.status()).as(reply.body()).isEqualTo(415);
    verifyNoInteractions(dispatcher);
  }

  @Test
  void requestTheFilterNeverSawHasNoVerifiedBody() {
    assertThat(SlackSignatureFilter.verifiedBody(HttpRequest.POST(COMMANDS, "text=help")))
        .isEqualTo(Optional.empty());
  }

  private static Http signedIn() {
    return api.as(ApiWebServer.person("member"));
  }

  private static URI uri(String path) {
    return api.anonymous().base().resolve(path);
  }

  private static String signature(String timestamp, byte[] body)
      throws GeneralSecurityException, IOException {
    ByteArrayOutputStream signed = new ByteArrayOutputStream();
    signed.write(("v0:" + timestamp + ":").getBytes(StandardCharsets.UTF_8));
    signed.write(body);
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    return "v0=" + HexFormat.of().formatHex(mac.doFinal(signed.toByteArray()));
  }

  private String loggedText() {
    return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList().toString();
  }

  private static Logger filterLogger() {
    return (Logger) LoggerFactory.getLogger(SlackSignatureFilter.class);
  }
}

package org.arguslog.api.slack.adapter.in.web;

import static org.arguslog.api.characterisation.support.Replies.assertEmpty;
import static org.arguslog.api.characterisation.support.Replies.assertNotFound;
import static org.arguslog.api.characterisation.support.Replies.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.arguslog.api.alerts.application.AlertDestinationUseCase;
import org.arguslog.api.alerts.application.AlertDestinationUseCase.DuplicateDestinationException;
import org.arguslog.api.alerts.application.AlertDestinationUseCase.InvalidDestinationConfigException;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.alerts.domain.DestinationKind;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.slack.application.port.SlackWorkspaceRepository;
import org.arguslog.api.slack.application.port.SlackWorkspaceWriteRepository;
import org.arguslog.api.slack.domain.SlackWorkspace;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

class IntegrationsSlackControllerTest {

  private static final Instant INSTALLED_AT = Instant.parse("2026-05-15T10:00:00Z");
  private static final String BASE = "/api/v1/orgs/1/integrations/slack/workspaces";
  private static final String SECRET_PATH = "/services/T000/B000/hook-secret";

  private static ApiWebServer api;
  private static SlackWorkspaceRepository reads;
  private static SlackWorkspaceWriteRepository writes;
  private static AlertDestinationUseCase destinations;

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final List<String> received = new ArrayList<>();
  private Person member;

  @BeforeAll
  static void start() {
    api =
        ApiWebServer.start(
            SlackWorkspaceRepository.class,
            SlackWorkspaceWriteRepository.class,
            AlertDestinationUseCase.class);
    reads = api.mock(SlackWorkspaceRepository.class);
    writes = api.mock(SlackWorkspaceWriteRepository.class);
    destinations = api.mock(AlertDestinationUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    member = ApiWebServer.person("member");
    api.joinOrganization(member.id(), 1);
    logs.start();
    controllerLogger().addAppender(logs);
  }

  @AfterEach
  void detachAppender() {
    controllerLogger().detachAppender(logs);
  }

  @Test
  void listReturnsScrubbedMetadataNeverInstallToken() {
    SlackWorkspace workspace =
        new SlackWorkspace(
            7L,
            "T123",
            "Acme",
            "xoxb-super-secret-do-not-leak",
            1L,
            101L,
            member.id(),
            INSTALLED_AT,
            null,
            "https://hooks.slack.com/services/T/B/hook-secret",
            "#alerts");
    when(reads.listForOrg(1L)).thenReturn(List.of(workspace));

    Reply reply = api.as(member).get(BASE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.contentType()).isEqualTo("application/json");
    Map<String, Object> row = reply.objects().getFirst();
    assertThat(row)
        .containsEntry("id", BigDecimal.valueOf(7))
        .containsEntry("slackTeamId", "T123")
        .containsEntry("slackTeamName", "Acme")
        .containsEntry("defaultProjectId", BigDecimal.valueOf(101))
        .containsEntry("active", true)
        .containsEntry("hasWebhook", true)
        .containsEntry("webhookChannel", "#alerts")
        .doesNotContainKeys("installToken", "webhookUrl");
    assertThat(reply.body()).doesNotContain("xoxb-super", "hook-secret");
  }

  @Test
  void deleteOnOwnedWorkspaceDeactivatesAndReturns204() {
    owns(workspace(7L, false));

    assertEmpty(api.as(member).delete(BASE + "/7"), 204);

    verify(writes).deactivate(7L);
  }

  @Test
  void deleteOnAlreadyDeactivatedWorkspaceIsIdempotent() {
    owns(workspace(7L, true));

    assertEmpty(api.as(member).delete(BASE + "/7"), 204);

    verify(writes, never()).deactivate(anyLong());
  }

  @Test
  void deleteCrossOrgReturns404WithoutLeakingExistence() {
    when(reads.listForOrg(1L)).thenReturn(List.of());

    assertNotFound(api.as(member).delete(BASE + "/99"), 99, BASE + "/99");

    verify(writes, never()).deactivate(anyLong());
  }

  @Test
  void patchSetsDefaultProjectWhenProjectBelongsToOrg() {
    owns(workspace(7L, false));
    api.ownProject(202, 1);
    when(writes.setDefaultProject(7L, 202L)).thenReturn(withProject(workspace(7L, false), 202L));

    Reply reply = api.as(member).patch(BASE + "/7", "{\"defaultProjectId\":202}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object())
        .containsEntry("defaultProjectId", BigDecimal.valueOf(202))
        .doesNotContainKey("installToken");
    verify(writes).setDefaultProject(7L, 202L);
  }

  @Test
  void patchClearsDefaultProjectWhenIdIsNull() {
    owns(workspace(7L, false));
    when(writes.setDefaultProject(7L, null)).thenReturn(withProject(workspace(7L, false), null));

    Reply reply = api.as(member).patch(BASE + "/7", "{\"defaultProjectId\":null}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object().get("defaultProjectId")).isNull();
    verify(writes).setDefaultProject(7L, null);
  }

  @Test
  void patchWithCrossOrgProjectReturns400() {
    owns(workspace(7L, false));
    api.ownProject(303, 2);

    assertAboutBlank(
        api.as(member).patch(BASE + "/7", "{\"defaultProjectId\":303}"),
        400,
        "Invalid project for workspace",
        "project 303 does not belong to this org",
        BASE + "/7");

    verify(writes, never()).setDefaultProject(anyLong(), any());
  }

  @Test
  void patchWithUnknownProjectReturns400() {
    owns(workspace(7L, false));

    assertAboutBlank(
        api.as(member).patch(BASE + "/7", "{\"defaultProjectId\":404}"),
        400,
        "Invalid project for workspace",
        "project 404 does not belong to this org",
        BASE + "/7");

    verify(writes, never()).setDefaultProject(anyLong(), any());
  }

  @Test
  void patchCrossOrgWorkspaceReturns404() {
    when(reads.listForOrg(1L)).thenReturn(List.of());

    assertNotFound(
        api.as(member).patch(BASE + "/99", "{\"defaultProjectId\":202}"), 99, BASE + "/99");

    verify(writes, never()).setDefaultProject(anyLong(), any());
  }

  @Test
  void manualConnectStoresTrimmedValuesForTheCaller() {
    api.ownProject(101, 1);
    when(writes.upsert(any(), any(), any(), anyLong(), any(), any(), any(), any()))
        .thenReturn(workspace(7L, false));

    Reply reply =
        api.as(member)
            .post(
                BASE,
                """
                {"slackTeamId":" T7 ","slackTeamName":" Acme ","botToken":" xoxb-tok ",
                 "webhookUrl":" https://hooks.slack.com/services/T/B/X ",
                 "webhookChannel":" #alerts ","defaultProjectId":101}
                """);

    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    assertThat(reply.header("location")).isEqualTo("7");
    assertThat(reply.object()).containsEntry("id", BigDecimal.valueOf(7));
    assertThat(reply.body()).doesNotContain("xoxb-");
    verify(writes)
        .upsert(
            "T7",
            "Acme",
            "xoxb-tok",
            1L,
            101L,
            member.id(),
            "https://hooks.slack.com/services/T/B/X",
            "#alerts");
  }

  @Test
  void manualConnectTreatsBlankOptionalFieldsAsAbsent() {
    when(writes.upsert(any(), any(), any(), anyLong(), any(), any(), any(), any()))
        .thenReturn(workspace(7L, false));

    Reply reply =
        api.as(member)
            .post(
                BASE,
                """
                {"slackTeamId":"T7","slackTeamName":"Acme","botToken":"xoxb-tok",
                 "webhookUrl":"  ","webhookChannel":""}
                """);

    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    verify(writes).upsert("T7", "Acme", "xoxb-tok", 1L, null, member.id(), null, null);
  }

  @Test
  void manualConnectRefusesIncompleteOrMistypedInput() {
    Map<String, String> refused =
        Map.of(
            "{}",
            "slackTeamId is required",
            "{\"slackTeamId\":\"T7\",\"slackTeamName\":\" \"}",
            "slackTeamName is required",
            "{\"slackTeamId\":\"T7\",\"slackTeamName\":\"Acme\"}",
            "botToken is required",
            "{\"slackTeamId\":\"T7\",\"slackTeamName\":\"Acme\",\"botToken\":\"xoxp-user\"}",
            "botToken must be a Slack bot token (starts with xoxb-)",
            "{\"slackTeamId\":\"T7\",\"slackTeamName\":\"Acme\",\"botToken\":\"xoxb-tok\","
                + "\"webhookUrl\":\"https://example.test/hook\"}",
            "webhookUrl must be a Slack incoming-webhook URL (https://hooks.slack.com/...)");

    refused.forEach(
        (body, detail) ->
            assertAboutBlank(
                api.as(member).post(BASE, body),
                400,
                "Invalid Slack workspace connect request",
                detail,
                BASE));

    verifyNoInteractions(writes);
  }

  @Test
  void manualConnectRefusesAProjectOfAnotherOrganization() {
    api.ownProject(303, 2);

    assertAboutBlank(
        api.as(member)
            .post(
                BASE,
                "{\"slackTeamId\":\"T7\",\"slackTeamName\":\"Acme\",\"botToken\":\"xoxb-tok\","
                    + "\"defaultProjectId\":303}"),
        400,
        "Invalid project for workspace",
        "project 303 does not belong to this org",
        BASE);

    verifyNoInteractions(writes);
  }

  @Test
  void alertDestinationIsCreatedFromTheStoredWebhook() {
    owns(withWebhook("https://hooks.slack.com/services/T/B/hook-secret", "#alerts"));
    when(destinations.create(eq(1L), eq(DestinationKind.SLACK), any(), any()))
        .thenReturn(destination(5L, "Slack: Acme #alerts"));
    ArgumentCaptor<JsonNode> config = ArgumentCaptor.forClass(JsonNode.class);

    Reply reply = api.as(member).send("POST", BASE + "/7/alert-destination", null);

    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    assertThat(reply.object())
        .containsOnlyKeys("id", "orgId", "kind", "name")
        .containsEntry("kind", "slack")
        .containsEntry("name", "Slack: Acme #alerts");
    verify(destinations)
        .create(eq(1L), eq(DestinationKind.SLACK), eq("Slack: Acme #alerts"), config.capture());
    assertThat(config.getValue().path("webhookUrl").asString())
        .isEqualTo("https://hooks.slack.com/services/T/B/hook-secret");
  }

  @Test
  void alertDestinationBodyWithoutAContentTypeIsUnsupported() {
    Reply reply =
        api.as(member).send("POST", BASE + "/7/alert-destination", "{\"name\":\"Slack\"}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(415);
    verifyNoInteractions(destinations);
  }

  @Test
  void alertDestinationTakesTheRequestedNameAndIgnoresABlankOne() {
    owns(withWebhook("https://hooks.slack.com/services/T/B/X", null));
    when(destinations.create(eq(1L), eq(DestinationKind.SLACK), any(), any()))
        .thenReturn(destination(5L, "Ops"));
    String path = BASE + "/7/alert-destination";

    assertThat(api.as(member).post(path, "{\"name\":\" Ops \"}").status()).isEqualTo(201);
    assertThat(api.as(member).post(path, "{\"name\":\" \"}").status()).isEqualTo(201);

    verify(destinations).create(eq(1L), eq(DestinationKind.SLACK), eq("Ops"), any());
    verify(destinations).create(eq(1L), eq(DestinationKind.SLACK), eq("Slack: Acme"), any());
  }

  @Test
  void repeatedAlertDestinationAnswersWithTheExistingSlackOne() {
    owns(withWebhook("https://hooks.slack.com/services/T/B/X", "#alerts"));
    when(destinations.create(anyLong(), any(), any(), any()))
        .thenThrow(new DuplicateDestinationException("name taken"));
    when(destinations.list(1L)).thenReturn(List.of(destination(5L, "Slack: Acme #alerts")));

    Reply reply = api.as(member).send("POST", BASE + "/7/alert-destination", null);

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("id", BigDecimal.valueOf(5));
  }

  @Test
  void duplicateNameWithoutAMatchingSlackDestinationStaysAConflict() {
    owns(withWebhook("https://hooks.slack.com/services/T/B/X", "#alerts"));
    when(destinations.create(anyLong(), any(), any(), any()))
        .thenThrow(new DuplicateDestinationException("name taken"));
    when(destinations.list(1L)).thenReturn(List.of(destination(5L, "Something else")));

    Reply reply = api.as(member).send("POST", BASE + "/7/alert-destination", null);

    assertThat(reply.status()).as(reply.body()).isEqualTo(409);
  }

  @Test
  void invalidDestinationIsA400WithAFixedText() {
    owns(withWebhook("https://internal.example.test/hook-secret", "#alerts"));
    when(destinations.create(anyLong(), any(), any(), any()))
        .thenThrow(new InvalidDestinationConfigException("webhookUrl must be an https URL"));
    String path = BASE + "/7/alert-destination";

    Reply reply = api.as(member).send("POST", path, null);

    assertProblem(
        reply,
        400,
        "invalid-alert-destination",
        "Invalid alert destination",
        "webhookUrl must be an https URL",
        path);
    assertThat(reply.body()).doesNotContain("hook-secret");
  }

  @Test
  void workspaceWithoutAWebhookIsUnprocessable() {
    owns(workspace(7L, false));

    for (String action : List.of("/7/alert-destination", "/7/test")) {
      assertAboutBlank(
          api.as(member).send("POST", BASE + action, null),
          422,
          "Slack workspace has no incoming webhook",
          "workspace 7 has no captured incoming-webhook; reinstall the Slack app",
          BASE + action);
    }

    verifyNoInteractions(destinations);
  }

  @Test
  void webhookActionsOnAnotherOrganizationsWorkspaceAre404() {
    when(reads.listForOrg(1L)).thenReturn(List.of());

    for (String action : List.of("/99/alert-destination", "/99/test")) {
      assertNotFound(api.as(member).send("POST", BASE + action, null), 99, BASE + action);
    }

    verifyNoInteractions(destinations);
  }

  @Test
  void testMessageIsPostedAsJsonToTheWebhook() throws IOException {
    try (Webhook webhook = new Webhook(200, "ok")) {
      owns(withWebhook(webhook.url(), "#alerts"));

      Reply reply = api.as(member).send("POST", BASE + "/7/test", null);

      assertThat(reply.status()).as(reply.body()).isEqualTo(200);
      assertThat(reply.object()).containsEntry("ok", true).containsEntry("channel", "#alerts");
      assertThat(received)
          .singleElement()
          .asString()
          .startsWith("application/json ")
          .contains("\"text\":", "alert delivery to #alerts is working.");
    }
  }

  @Test
  void testMessageWithoutAChannelNameSaysThisChannel() throws IOException {
    try (Webhook webhook = new Webhook(204, "")) {
      owns(withWebhook(webhook.url(), null));

      Reply reply = api.as(member).send("POST", BASE + "/7/test", null);

      assertThat(reply.status()).as(reply.body()).isEqualTo(200);
      assertThat(received).singleElement().asString().contains("delivery to this channel");
    }
  }

  @Test
  void rejectedTestMessageShowsTheStatusAndNeverTheProviderBody() throws IOException {
    String rawBody = "no_service: upstream slack-gw-7.corp.internal refused " + SECRET_PATH;
    try (Webhook webhook = new Webhook(403, rawBody)) {
      owns(withWebhook(webhook.url(), "#alerts"));

      Reply reply = api.as(member).send("POST", BASE + "/7/test", null);

      assertTestFailed(reply, "Slack returned HTTP 403");
      assertThat(reply.body())
          .doesNotContain("no_service", "corp.internal", "hook-secret", "127.0.0.1");
      assertThat(loggedText()).doesNotContain("no_service", "corp.internal", "hook-secret");
    }
  }

  @Test
  void unreachableWebhookIsAFixedNetworkError() throws IOException {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }
    owns(withWebhook("http://127.0.0.1:" + closedPort + SECRET_PATH, "#alerts"));

    Reply reply = api.as(member).send("POST", BASE + "/7/test", null);

    assertTestFailed(reply, "network error talking to Slack");
    assertThat(reply.body()).doesNotContain("127.0.0.1", "hook-secret", "Exception");
    assertThat(loggedText()).doesNotContain("hook-secret");
  }

  @Test
  void transportExceptionTextNeverReachesTheClientOrTheLog() throws Exception {
    String transportText = "connect to slack-gw-7.corp.internal" + SECRET_PATH + " failed";

    Reply reply = testMessageFailingWith(new IOException(transportText));

    assertTestFailed(reply, "network error talking to Slack");
    assertThat(reply.body()).doesNotContain("corp.internal", "hook-secret");
    assertThat(loggedText()).contains("IOException").doesNotContain("corp.internal", "hook-secret");
  }

  @Test
  void interruptedTestMessageIsAFixedError() throws Exception {
    Reply reply = testMessageFailingWith(new InterruptedException("interrupted " + SECRET_PATH));

    assertTestFailed(reply, "interrupted while waiting for Slack");
    assertThat(reply.body()).doesNotContain("hook-secret");
  }

  // The controller builds its own HttpClient, so a failing transport has to be put in its place.
  private Reply testMessageFailingWith(Exception failure) throws Exception {
    owns(withWebhook("https://hooks.slack.com/services/T/B/X", "#alerts"));
    HttpClient broken = mock(HttpClient.class);
    when(broken.send(any(), any())).thenThrow(failure);
    Object controller = api.bean(IntegrationsSlackController.class);
    Field field = IntegrationsSlackController.class.getDeclaredField("http");
    field.setAccessible(true);
    Object original = field.get(controller);
    field.set(controller, broken);
    try {
      return api.as(member).send("POST", BASE + "/7/test", null);
    } finally {
      field.set(controller, original);
    }
  }

  private static void assertTestFailed(Reply reply, String detail) {
    assertAboutBlank(reply, 502, "Slack test message failed", detail, BASE + "/7/test");
  }

  private static void assertAboutBlank(
      Reply reply, int status, String title, String detail, String instance) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(status);
    assertThat(reply.contentType()).isEqualTo("application/problem+json");
    assertThat(reply.object())
        .isEqualTo(
            Map.of(
                "type",
                "about:blank",
                "title",
                title,
                "status",
                BigDecimal.valueOf(status),
                "detail",
                detail,
                "instance",
                instance));
  }

  private String loggedText() {
    return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList().toString();
  }

  private static Logger controllerLogger() {
    return (Logger) LoggerFactory.getLogger(IntegrationsSlackController.class);
  }

  private static void owns(SlackWorkspace workspace) {
    when(reads.listForOrg(1L)).thenReturn(List.of(workspace));
  }

  private static AlertDestination destination(long id, String name) {
    return new AlertDestination(id, 1L, DestinationKind.SLACK, name, "{}", true, INSTALLED_AT);
  }

  private static SlackWorkspace workspace(long id, boolean deactivated) {
    return new SlackWorkspace(
        id,
        "T" + id,
        "Acme",
        "xoxb-tok",
        1L,
        101L,
        UUID.fromString("11111111-2222-3333-4444-555555555555"),
        INSTALLED_AT,
        deactivated ? INSTALLED_AT : null,
        null,
        null);
  }

  private static SlackWorkspace withProject(SlackWorkspace w, Long projectId) {
    return new SlackWorkspace(
        w.id(),
        w.slackTeamId(),
        w.slackTeamName(),
        w.installToken(),
        w.orgId(),
        projectId,
        w.installedByUserId(),
        w.installedAt(),
        w.deactivatedAt(),
        w.webhookUrl(),
        w.webhookChannel());
  }

  private static SlackWorkspace withWebhook(String url, String channel) {
    SlackWorkspace w = workspace(7L, false);
    return new SlackWorkspace(
        w.id(),
        w.slackTeamId(),
        w.slackTeamName(),
        w.installToken(),
        w.orgId(),
        w.defaultProjectId(),
        w.installedByUserId(),
        w.installedAt(),
        w.deactivatedAt(),
        url,
        channel);
  }

  /** A local stand-in for Slack's incoming webhook that records what it was sent. */
  private final class Webhook implements AutoCloseable {

    private final HttpServer server;

    Webhook(int status, String body) throws IOException {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/",
          exchange -> {
            received.add(
                exchange.getRequestHeaders().getFirst("Content-Type")
                    + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] answer = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, answer.length == 0 ? -1 : answer.length);
            try (OutputStream out = exchange.getResponseBody()) {
              out.write(answer);
            }
          });
      server.start();
    }

    String url() {
      return "http://127.0.0.1:" + server.getAddress().getPort() + SECRET_PATH;
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }
}

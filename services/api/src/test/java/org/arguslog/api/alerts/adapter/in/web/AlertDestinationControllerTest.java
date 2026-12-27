package org.arguslog.api.alerts.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.arguslog.api.alerts.application.AlertDestinationTester;
import org.arguslog.api.alerts.application.AlertDestinationUseCase;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.alerts.domain.DestinationKind;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.security.domain.PatScope;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

class AlertDestinationControllerTest {

  private static final String BASE = "/api/v1/orgs/1/alert-destinations";
  private static final String WEBHOOK_BODY =
      "{\"kind\":\"webhook\",\"name\":\"x\",\"config\":{\"url\":\"https://x\"}}";
  private static final String RAW_PROVIDER_BODY =
      "<html>upstream db-7.internal.invalid refused: bot123:fake-token-000"
          + " java.net.ConnectException</html>";

  private static ApiWebServer api;
  private static AlertDestinationUseCase useCase;

  private final Person member = ApiWebServer.person("member");

  @BeforeAll
  static void start() {
    api =
        ApiWebServer.start(
            Map.of("RESEND_API_KEY", "test-resend-key"), AlertDestinationUseCase.class);
    useCase = api.mock(AlertDestinationUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    api.joinOrganization(member.id(), 1);
  }

  @Test
  void listReturnsScrubbedMetadataNeverConfig() {
    when(useCase.list(1L))
        .thenReturn(
            List.of(
                destination(
                    DestinationKind.TELEGRAM,
                    "ops",
                    "{\"chatId\":\"-100\",\"botToken\":\"super-secret-do-not-leak\"}")));

    Reply reply = caller().get(BASE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects()).hasSize(1);
    assertThat(reply.objects().getFirst())
        .containsEntry("id", new BigDecimal(7))
        .containsEntry("kind", "telegram")
        .containsEntry("name", "ops")
        .doesNotContainKey("config");
    assertThat(reply.body()).doesNotContain("super-secret");
  }

  @Test
  void postCreatesAndReturns201() {
    when(useCase.create(eq(1L), eq(DestinationKind.TELEGRAM), eq("ops"), any()))
        .thenReturn(destination(DestinationKind.TELEGRAM, "ops", "{}"));

    Reply reply =
        caller()
            .post(
                BASE,
                """
                { "kind": "telegram", "name": "ops",
                  "config": { "chatId": "-100", "botToken": "abc:123" } }
                """);

    assertThat(reply.status()).isEqualTo(201);
    assertThat(reply.header("location")).isEqualTo("7");
    assertThat(reply.object())
        .containsEntry("id", new BigDecimal(7))
        .containsEntry("kind", "telegram");
  }

  @Test
  void postWithUnknownKindIs400ProblemJson() {
    Reply reply = caller().post(BASE, "{\"kind\":\"sms\",\"name\":\"x\",\"config\":{}}");

    Replies.assertProblem(
        reply,
        400,
        "invalid-alert-destination",
        "Invalid alert destination",
        "kind must be one of: telegram, email, slack, webhook, github_issue",
        BASE);
  }

  @Test
  void postPropagatesValidationFromUseCase() {
    when(useCase.create(anyLong(), any(), anyString(), any()))
        .thenThrow(
            new AlertDestinationUseCase.InvalidDestinationConfigException(
                "telegram destination requires a non-empty string 'botToken'"));

    Reply reply =
        caller()
            .post(
                BASE, "{\"kind\":\"telegram\",\"name\":\"ops\",\"config\":{\"chatId\":\"-100\"}}");

    assertThat(reply.status()).isEqualTo(400);
    assertThat(reply.object().get("detail")).asString().contains("botToken");
  }

  @Test
  void duplicateNameIsAConflict() {
    when(useCase.create(anyLong(), any(), anyString(), any()))
        .thenThrow(
            new AlertDestinationUseCase.DuplicateDestinationException(
                "a destination named 'x' already exists"));

    Reply reply = caller().post(BASE, WEBHOOK_BODY);

    Replies.assertProblem(
        reply,
        409,
        "duplicate-alert-destination",
        "Duplicate alert destination",
        "a destination named 'x' already exists",
        BASE);
  }

  @Test
  void getOneReturnsTheRowWhenFound() {
    when(useCase.get(1L, 7L))
        .thenReturn(Optional.of(destination(DestinationKind.SLACK, "ops", "{}")));

    Reply reply = caller().get(BASE + "/7");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("kind", "slack");
  }

  @Test
  void getOneIs404WhenMissing() {
    when(useCase.get(1L, 999L)).thenReturn(Optional.empty());

    Replies.assertNotFound(caller().get(BASE + "/999"), 999, BASE + "/999");
  }

  @Test
  void putUpdatesAndReturns200() {
    when(useCase.update(eq(1L), eq(7L), eq("renamed"), any()))
        .thenReturn(Optional.of(destination(DestinationKind.WEBHOOK, "renamed", "{}")));

    Reply reply =
        caller()
            .put(
                BASE + "/7",
                "{\"kind\":\"webhook\",\"name\":\"renamed\",\"config\":{\"url\":\"https://x\"}}");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("name", "renamed");
  }

  @Test
  void putIs404WhenMissing() {
    when(useCase.update(eq(1L), eq(999L), eq("x"), any())).thenReturn(Optional.empty());

    Replies.assertNotFound(caller().put(BASE + "/999", WEBHOOK_BODY), 999, BASE + "/999");
  }

  @Test
  void deleteReturns204AndCallsUseCase() {
    when(useCase.delete(1L, 7L)).thenReturn(true);

    Reply reply = caller().delete(BASE + "/7");

    Replies.assertEmpty(reply, 204);
    verify(useCase).delete(1L, 7L);
  }

  @Test
  void deleteIs404WhenMissing() {
    when(useCase.delete(1L, 999L)).thenReturn(false);

    Replies.assertNotFound(caller().delete(BASE + "/999"), 999, BASE + "/999");
  }

  @Test
  void enabledToggleReachesTheUseCase() {
    when(useCase.setEnabled(1L, 7L, false))
        .thenReturn(Optional.of(destination(DestinationKind.SLACK, "ops", "{}")));

    Reply reply = caller().patch(BASE + "/7/enabled", "{\"enabled\":false}");

    assertThat(reply.status()).isEqualTo(200);
    verify(useCase).setEnabled(1L, 7L, false);
  }

  @Test
  void enabledToggleWithoutTheFieldIs400() {
    Reply reply = caller().patch(BASE + "/7/enabled", "{}");

    Replies.assertProblem(
        reply,
        400,
        "invalid-alert-destination",
        "Invalid alert destination",
        "body must contain a boolean 'enabled' field",
        BASE + "/7/enabled");
    verify(useCase, never()).setEnabled(anyLong(), anyLong(), eq(true));
  }

  @Test
  void enabledToggleOfAMissingDestinationIs404() {
    when(useCase.setEnabled(1L, 999L, true)).thenReturn(Optional.empty());

    Reply reply = caller().patch(BASE + "/999/enabled", "{\"enabled\":true}");

    Replies.assertNotFound(reply, 999, BASE + "/999/enabled");
  }

  @Test
  void postWithPatLackingAlertsWriteIs403() {
    Reply reply = token(PatScope.ALERTS_READ).post(BASE, WEBHOOK_BODY);

    assertThat(reply.status()).isEqualTo(403);
    verifyNoInteractions(useCase);
  }

  @Test
  void putWithPatLackingAlertsWriteIs403() {
    Reply reply = token(PatScope.ALERTS_READ).put(BASE + "/7", WEBHOOK_BODY);

    assertThat(reply.status()).isEqualTo(403);
    verifyNoInteractions(useCase);
  }

  @Test
  void deleteWithPatLackingAlertsWriteIs403() {
    Reply reply = token(PatScope.ISSUES_READ).delete(BASE + "/7");

    assertThat(reply.status()).isEqualTo(403);
    verifyNoInteractions(useCase);
  }

  @Test
  void testSendAnswersWithTheTargetAndKind() throws Exception {
    stored(DestinationKind.WEBHOOK, "{\"url\":\"https://hooks.example.test/x\"}");
    HttpClient transport = transportAnswering(200, RAW_PROVIDER_BODY);

    Reply reply = caller().send("POST", BASE + "/7/test", null);

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object())
        .isEqualTo(Map.of("ok", true, "target", "https://hooks.example.test/x", "kind", "webhook"));
    ArgumentCaptor<HttpRequest> sent = ArgumentCaptor.forClass(HttpRequest.class);
    verify(transport).send(sent.capture(), any());
    assertThat(sent.getValue().uri()).hasToString("https://hooks.example.test/x");
  }

  @Test
  void testSendOfAMissingDestinationIs404() {
    when(useCase.get(1L, 999L)).thenReturn(Optional.empty());

    Reply reply = caller().send("POST", BASE + "/999/test", null);

    Replies.assertNotFound(reply, 999, BASE + "/999/test");
  }

  @TestFactory
  Stream<DynamicTest> providerResponseBodyNeverReachesTheClient() {
    return Stream.of(
            new ProviderAnswer(
                "slack rejects",
                DestinationKind.SLACK,
                "{\"webhookUrl\":\"https://hooks.example.test/x\"}",
                500,
                RAW_PROVIDER_BODY,
                "Slack returned HTTP 500"),
            new ProviderAnswer(
                "webhook rejects",
                DestinationKind.WEBHOOK,
                "{\"url\":\"https://hooks.example.test/x\"}",
                418,
                RAW_PROVIDER_BODY,
                "Webhook returned HTTP 418"),
            new ProviderAnswer(
                "telegram rejects",
                DestinationKind.TELEGRAM,
                "{\"botToken\":\"123:fake\",\"chatId\":\"-100\"}",
                401,
                RAW_PROVIDER_BODY,
                "Telegram returned HTTP 401"),
            new ProviderAnswer(
                "telegram says ok=false",
                DestinationKind.TELEGRAM,
                "{\"botToken\":\"123:fake\",\"chatId\":\"-100\"}",
                200,
                "{\"ok\":false,\"description\":\"db-7.internal.invalid fake-token-000\"}",
                "Telegram rejected the test message (ok=false)"),
            new ProviderAnswer(
                "telegram answers no JSON",
                DestinationKind.TELEGRAM,
                "{\"botToken\":\"123:fake\",\"chatId\":\"-100\"}",
                200,
                RAW_PROVIDER_BODY,
                "Telegram returned a response that is not JSON"),
            new ProviderAnswer(
                "resend rejects",
                DestinationKind.EMAIL,
                "{\"to\":[\"ops@example.test\"]}",
                422,
                RAW_PROVIDER_BODY,
                "Resend returned HTTP 422"),
            new ProviderAnswer(
                "github rejects",
                DestinationKind.GITHUB_ISSUE,
                "{\"owner\":\"acme\",\"repo\":\"web\",\"token\":\"fake-gh\"}",
                500,
                RAW_PROVIDER_BODY,
                "GitHub returned HTTP 500"))
        .map(
            answer ->
                DynamicTest.dynamicTest(
                    answer.name(),
                    () -> {
                      reset();
                      stored(answer.kind(), answer.config());
                      transportAnswering(answer.status(), answer.body());
                      assertTestFailedWith(answer.expectedDetail());
                    }));
  }

  @TestFactory
  Stream<DynamicTest> transportErrorTextNeverReachesTheClient() {
    Map<DestinationKind, List<String>> cases =
        Map.of(
            DestinationKind.SLACK,
            List.of(
                "{\"webhookUrl\":\"https://hooks.example.test/x\"}",
                "network error while contacting the destination"),
            DestinationKind.EMAIL,
            List.of("{\"to\":[\"ops@example.test\"]}", "network error talking to Resend"),
            DestinationKind.GITHUB_ISSUE,
            List.of(
                "{\"owner\":\"acme\",\"repo\":\"web\",\"token\":\"fake-gh\"}",
                "network error talking to GitHub"));
    return cases.entrySet().stream()
        .map(
            entry ->
                DynamicTest.dynamicTest(
                    entry.getKey().dbValue(),
                    () -> {
                      reset();
                      stored(entry.getKey(), entry.getValue().get(0));
                      HttpClient transport = mock(HttpClient.class);
                      when(transport.send(any(), any()))
                          .thenThrow(new ConnectException(RAW_PROVIDER_BODY));
                      useTransport(transport);
                      assertTestFailedWith(entry.getValue().get(1));
                    }));
  }

  @Test
  void unreadableStoredConfigIsReportedWithoutItsContent() throws Exception {
    stored(DestinationKind.SLACK, "{\"webhookUrl\": fake-token-000");
    useTransport(mock(HttpClient.class));

    assertTestFailedWith("destination 7 config is not valid JSON");
  }

  private void assertTestFailedWith(String detail) {
    Logger logger = (Logger) LoggerFactory.getLogger(AlertDestinationTester.class);
    ListAppender<ILoggingEvent> log = new ListAppender<>();
    log.start();
    logger.addAppender(log);
    try {
      Reply reply = caller().send("POST", BASE + "/7/test", null);

      assertThat(reply.status()).as(reply.body()).isEqualTo(502);
      assertThat(reply.contentType()).isEqualTo("application/problem+json");
      assertThat(reply.object())
          .containsEntry("title", "Test message failed")
          .containsEntry("detail", detail);
      assertThat(reply.body())
          .doesNotContain("internal.invalid", "fake-token", "Exception", "<html>");
      assertThat(log.list)
          .allSatisfy(
              event ->
                  assertThat(event.getFormattedMessage())
                      .doesNotContain("internal.invalid", "fake-token", "<html>"));
    } finally {
      logger.detachAppender(log);
    }
  }

  private static void stored(DestinationKind kind, String config) {
    when(useCase.get(1L, 7L)).thenReturn(Optional.of(destination(kind, "ops", config)));
  }

  @SuppressWarnings("unchecked")
  private static HttpClient transportAnswering(int status, String body)
      throws IOException, InterruptedException, ReflectiveOperationException {
    HttpResponse<Object> response = mock(HttpResponse.class);
    when(response.statusCode()).thenReturn(status);
    when(response.body()).thenReturn(body);
    HttpClient transport = mock(HttpClient.class);
    when(transport.send(any(), any())).thenReturn(response);
    useTransport(transport);
    return transport;
  }

  // The tester builds its own client and two provider URLs are fixed: no other way to stay local.
  private static void useTransport(HttpClient transport) throws ReflectiveOperationException {
    Field field = AlertDestinationTester.class.getDeclaredField("http");
    field.setAccessible(true);
    field.set(api.bean(AlertDestinationTester.class), transport);
  }

  private Http caller() {
    return api.as(member);
  }

  private Http token(PatScope scope) {
    return api.asToken(member.id(), scope);
  }

  private static AlertDestination destination(DestinationKind kind, String name, String config) {
    return new AlertDestination(7L, 1L, kind, name, config, Instant.parse("2026-05-05T10:00:00Z"));
  }

  private record ProviderAnswer(
      String name,
      DestinationKind kind,
      String config,
      int status,
      String body,
      String expectedDetail) {}
}

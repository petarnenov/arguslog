package org.arguslog.worker.alert.adapter.out;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.micronaut.context.ApplicationContext;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.arguslog.worker.alert.adapter.out.email.EmailProperties;
import org.arguslog.worker.alert.adapter.out.email.ResendEmailDispatcher;
import org.arguslog.worker.alert.adapter.out.github.GithubIssueAlertDispatcher;
import org.arguslog.worker.alert.adapter.out.github.GithubIssueProperties;
import org.arguslog.worker.alert.adapter.out.slack.SlackAlertDispatcher;
import org.arguslog.worker.alert.adapter.out.slack.SlackProperties;
import org.arguslog.worker.alert.adapter.out.telegram.TelegramAlertDispatcher;
import org.arguslog.worker.alert.adapter.out.telegram.TelegramProperties;
import org.arguslog.worker.alert.adapter.out.webhook.WebhookAlertDispatcher;
import org.arguslog.worker.alert.adapter.out.webhook.WebhookProperties;
import org.arguslog.worker.alert.domain.Alert;
import org.arguslog.worker.alert.domain.AlertDestination;
import org.arguslog.worker.alert.domain.AlertDestination.Kind;
import org.arguslog.worker.support.WorkerContexts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * The exact request bytes each dispatcher sent before the framework change, written with the
 * production-configured object mapper.
 */
class DispatcherWireBytesTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final AlertsProperties ALERTS = new AlertsProperties("https://arguslog.example");
  private static final Alert ALERT =
      new Alert(
          7L,
          "errors-in-prod",
          101L,
          "web",
          "acme",
          42L,
          "TypeError: x is undefined",
          "error",
          5L,
          Instant.parse("2026-05-05T11:55:00Z"),
          Instant.parse("2026-05-05T12:00:00Z"));

  private static ApplicationContext context;
  private static ObjectMapper mapper;
  private WireMockServer server;

  @BeforeAll
  static void createMapper() {
    context =
        WorkerContexts.builder(
                Map.of(
                    "DATABASE_URL", "jdbc:postgresql://127.0.0.1:1/arguslog",
                    "REDIS_URL", "redis://127.0.0.1:1",
                    "ARGUSLOG_WORKER_STREAM_ENABLED", "false",
                    "ARGUSLOG_WORKER_ALERTS_STREAM_ENABLED", "false"))
            .start();
    mapper = context.getBean(ObjectMapper.class);
  }

  @AfterAll
  static void closeContext() {
    context.close();
  }

  @BeforeEach
  void startServer() {
    server = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
    server.start();
    server.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(200)));
  }

  @AfterEach
  void stopServer() {
    server.stop();
  }

  @Test
  void webhookBodyAndSignature() throws GeneralSecurityException {
    String expected =
        "{\"alert\":{\"ruleId\":7,\"ruleName\":\"errors-in-prod\",\"projectId\":101,\"projectSlug\":\"web\",\"orgSlug\":\"acme\",\"issueId\":42,\"issueTitle\":\"TypeError: x is undefined\",\"level\":\"error\",\"occurrenceCount\":5,\"firstSeenAt\":\"2026-05-05T11:55:00Z\",\"lastSeenAt\":\"2026-05-05T12:00:00Z\",\"url\":\"https://arguslog.example/orgs/acme/projects/101/issues/42\"}}";

    new WebhookAlertDispatcher(new WebhookProperties(TIMEOUT), ALERTS, mapper)
        .dispatch(
            ALERT,
            destination(
                Kind.WEBHOOK,
                "{\"url\":\"" + server.baseUrl() + "/hook\",\"secret\":\"signing-key\"}"));

    LoggedRequest request = sentTo("/hook").getFirst();
    assertThat(request.getBody()).isEqualTo(expected.getBytes(StandardCharsets.UTF_8));
    assertThat(request.getHeader("X-Arguslog-Signature"))
        .isEqualTo("sha256=" + hmac("signing-key", expected));
  }

  @Test
  void slackBody() {
    String expected =
        "{\"text\":\":rotating_light: *error* in *web*\\nTypeError: x is undefined\\n5x · first seen 2026-05-05T11:55:00Z\\n<https://arguslog.example/orgs/acme/projects/101/issues/42|Open in Arguslog>\\n_rule: errors-in-prod_\",\"blocks\":[{\"type\":\"section\",\"text\":{\"type\":\"mrkdwn\",\"text\":\":rotating_light: *<https://arguslog.example/orgs/acme/projects/101/issues/42|TypeError: x is undefined>*\\nerror in *web* · 5× · first seen 2026-05-05T11:55:00Z\\n_rule: errors-in-prod_\"}},{\"type\":\"actions\",\"elements\":[{\"type\":\"button\",\"text\":{\"type\":\"plain_text\",\"text\":\"Resolve\"},\"action_id\":\"resolve:42\",\"value\":\"resolve:42\",\"style\":\"primary\"},{\"type\":\"button\",\"text\":{\"type\":\"plain_text\",\"text\":\"Ignore\"},\"action_id\":\"ignore:42\",\"value\":\"ignore:42\"},{\"type\":\"button\",\"text\":{\"type\":\"plain_text\",\"text\":\"Open in Arguslog\"},\"url\":\"https://arguslog.example/orgs/acme/projects/101/issues/42\",\"action_id\":\"open:noop:N\"}]}]}";

    new SlackAlertDispatcher(new SlackProperties(TIMEOUT), ALERTS, mapper)
        .dispatch(
            ALERT, destination(Kind.SLACK, "{\"webhookUrl\":\"" + server.baseUrl() + "/slack\"}"));

    String body =
        new String(sentTo("/slack").getFirst().getBody(), StandardCharsets.UTF_8)
            // The link button carries a nanoTime suffix that differs on every send.
            .replaceFirst("open:noop:\\d+", "open:noop:N");
    assertThat(body).isEqualTo(expected);
  }

  @Test
  void telegramBody() {
    String expected =
        "{\"chat_id\":\"-1001234\",\"text\":\"🚨 *error* in *web*\\nTypeError: x is undefined\\n5x · first seen 2026-05-05T11:55:00Z\\nhttps://arguslog.example/orgs/acme/projects/101/issues/42\\n_rule: errors-in-prod_\",\"parse_mode\":\"Markdown\",\"disable_web_page_preview\":true}";
    TelegramAlertDispatcher dispatcher =
        new TelegramAlertDispatcher(
            new TelegramProperties(server.baseUrl(), "test-token", TIMEOUT), ALERTS, mapper);

    dispatcher.dispatch(ALERT, destination(Kind.TELEGRAM, "{\"chatId\":\"-1001234\"}"));
    dispatcher.dispatch(ALERT, destination(Kind.TELEGRAM, "{\"chatId\":-1001234}"));

    assertThat(sentTo("/bottest-token/sendMessage"))
        .hasSize(2)
        .allSatisfy(
            request ->
                assertThat(request.getBody()).isEqualTo(expected.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void emailBody() {
    String expected =
        "{\"from\":\"alerts@arguslog.example\",\"to\":[\"ops@example.com\",\"dev@example.com\"],\"subject\":\"[Arguslog] error in web: TypeError: x is undefined\",\"text\":\"TypeError: x is undefined\\n\\nProject:    web (acme)\\nLevel:      error\\nOccurrences: 5\\nFirst seen: 2026-05-05T11:55:00Z\\nLast seen:  2026-05-05T12:00:00Z\\n\\nOpen: https://arguslog.example/orgs/acme/projects/101/issues/42\\n\\n— rule: errors-in-prod\"}";
    EmailProperties properties =
        new EmailProperties(server.baseUrl(), "test-key", "alerts@arguslog.example", TIMEOUT);

    new ResendEmailDispatcher(properties, ALERTS, mapper)
        .dispatch(
            ALERT, destination(Kind.EMAIL, "{\"to\":[\"ops@example.com\",\"dev@example.com\"]}"));

    assertThat(sentTo("/emails").getFirst().getBody())
        .isEqualTo(expected.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void githubIssueAndRestAssigneeBodies() {
    String expectedIssue =
        "{\"title\":\"[Arguslog] error in web: TypeError: x is undefined\",\"body\":\"## Arguslog auto-triage — TypeError: x is undefined\\n\\nA new error fired in **web**. This issue is assigned to **@jane-doe** (GitHub Copilot's coding agent) — please pick it up, identify the root cause in this repository, and open a *draft* PR with the smallest plausible fix.\\n\\n### Summary\\n\\n| | |\\n|---|---|\\n| Level | `error` |\\n| Occurrences | 5 |\\n| First seen | 2026-05-05T11:55:00Z |\\n| Last seen | 2026-05-05T12:00:00Z |\\n| Arguslog issue | [https://arguslog.example/orgs/acme/projects/101/issues/42](https://arguslog.example/orgs/acme/projects/101/issues/42) |\\n\\n### Stack trace (most recent event)\\n\\n```\\nNo symbolicated frames available.\\n```\\n\\n### Recent breadcrumbs\\n\\nNo breadcrumbs recorded.\\n\\n### Suggested approach\\n\\n1. Read the stack trace. The top frame's file + line is the place to start.\\n2. Grep the repo for that file. Read the surrounding code.\\n3. Form a hypothesis (what input would produce this error? what invariant was missed?).\\n4. Make the smallest plausible change. If the cause isn't obvious from the data, open the PR as draft with `WIP:` in the title and write your uncertainty into both the PR body and a comment on this issue.\\n5. The PR should `Closes #` this issue and link back to the Arguslog issue URL above.\\n\\n---\\n*Created automatically by Arguslog.*\\n\",\"labels\":[\"arguslog-auto-triage\"]}";
    server.stubFor(
        post(urlPathEqualTo("/repos/acme/web/issues"))
            .willReturn(
                aResponse().withStatus(201).withBody("{\"number\":12,\"node_id\":\"I_node\"}")));

    github()
        .dispatch(
            ALERT,
            destination(
                Kind.GITHUB_ISSUE,
                "{\"owner\":\"acme\",\"repo\":\"web\",\"token\":\"t\",\"assignee\":\"jane-doe\"}"));

    assertThat(sentTo("/repos/acme/web/issues").getFirst().getBody())
        .isEqualTo(expectedIssue.getBytes(StandardCharsets.UTF_8));
    assertThat(sentTo("/repos/acme/web/issues/12/assignees").getFirst().getBodyAsString())
        .isEqualTo("{\"assignees\":[\"jane-doe\"]}");
  }

  @Test
  void githubGraphqlBodies() {
    server.stubFor(
        post(urlPathEqualTo("/repos/acme/web/issues"))
            .willReturn(
                aResponse().withStatus(201).withBody("{\"number\":12,\"node_id\":\"I_node\"}")));
    server.stubFor(
        post(urlPathEqualTo("/graphql"))
            .withRequestBody(containing("suggestedActors"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(
                        "{\"data\":{\"repository\":{\"suggestedActors\":{\"nodes\":"
                            + "[{\"id\":\"BOT_node\",\"login\":\"copilot-swe-agent\"}]}}}}")));

    github()
        .dispatch(
            ALERT,
            destination(
                Kind.GITHUB_ISSUE, "{\"owner\":\"acme\",\"repo\":\"web\",\"token\":\"t\"}"));

    assertThat(sentTo("/graphql"))
        .extracting(LoggedRequest::getBodyAsString)
        .containsExactly(
            "{\"query\":\"query($owner:String!,$repo:String!){repository(owner:$owner,name:$repo){suggestedActors(capabilities:[CAN_BE_ASSIGNED],first:100){nodes{__typename ... on Bot{id login} ... on User{id login}}}}}\",\"variables\":{\"owner\":\"acme\",\"repo\":\"web\"}}",
            "{\"query\":\"mutation($id:ID!,$actorIds:[ID!]!){replaceActorsForAssignable(input:{assignableId:$id,actorIds:$actorIds}){assignable{... on Issue{number assignees(first:5){nodes{login}}}}}}\",\"variables\":{\"id\":\"I_node\",\"actorIds\":[\"BOT_node\"]}}");
  }

  private GithubIssueAlertDispatcher github() {
    return new GithubIssueAlertDispatcher(
        new GithubIssueProperties(server.baseUrl(), TIMEOUT),
        ALERTS,
        (projectId, issueId) -> Optional.empty(),
        mapper);
  }

  private List<LoggedRequest> sentTo(String path) {
    return server.findAll(postRequestedFor(urlPathEqualTo(path)));
  }

  private static AlertDestination destination(Kind kind, String config) {
    return new AlertDestination(99L, 1L, kind, "destination", config);
  }

  private static String hmac(String key, String body) throws GeneralSecurityException {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
  }
}

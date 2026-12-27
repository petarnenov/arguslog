package org.arguslog.api.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.stream.Stream;
import org.arguslog.api.characterisation.support.ApiService;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.LocalHttpSink;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.characterisation.support.SlackSigner;
import org.arguslog.api.characterisation.support.Tenant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

class SlackCharacterisationTest {

  private static final String COMMANDS = "/api/v1/slack/commands";
  private static final String INTERACTIVITY = "/api/v1/slack/interactivity";

  private static ApiService api;
  private static SlackSigner signer;
  private static Tenant alpha;
  private static Tenant beta;

  @BeforeAll
  static void start() {
    api = ApiService.start();
    signer = new SlackSigner(api.slackSigningSecret());
    alpha = Tenant.create(api, "alpha");
    beta = Tenant.create(api, "beta");
    connect(alpha, "T0ALPHA");
    connect(beta, "T0BETA");
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @Test
  void signatureCoversTheRawBodyExactlyAsSent() {
    String raw = "team_id=T0ALPHA&team_domain=a%20b+c&command=%2farguslog&text=%69ssues&extra=~*";

    assertThat(command(raw).get("text")).isEqualTo("Issues in alpha-org");
  }

  @Test
  void commandAnswersWithTheIssuesOfTheWorkspacesOrganisationOnly() {
    Reply first = signedPost(COMMANDS, slash("T0ALPHA", "issues"));
    Reply second = signedPost(COMMANDS, slash("T0BETA", "issues"));

    assertThat(first.contentType()).isEqualTo("application/json");
    assertThat(first.object())
        .containsEntry("response_type", "ephemeral")
        .containsEntry("text", "Issues in alpha-org");
    assertThat(first.body()).contains(issueUrl(alpha, "alpha")).doesNotContain("beta");
    assertThat(second.body()).contains(issueUrl(beta, "beta")).doesNotContain("alpha");
  }

  @Test
  void organisationOfACommandDoesNotLeakIntoTheNextRequest() {
    command(slash("T0BETA", "issues"));
    String path = beta.project() + "/issues";

    Reply reply = api.as(alpha.owner()).get(path);

    Replies.assertNotFound(reply, beta.projectId(), path);
  }

  @Test
  void resolveCommandIsAnnouncedInTheChannel() {
    Tenant gamma = Tenant.create(api, "gamma");
    connect(gamma, "T0GAMMA");

    Map<String, Object> answer = command(slash("T0GAMMA", "resolve " + gamma.issueId()));

    assertThat(answer).containsEntry("response_type", "in_channel");
    assertThat((String) answer.get("text")).contains("Resolved");
    assertThat(status(gamma)).isEqualTo("resolved");
  }

  @TestFactory
  Stream<DynamicTest> anotherTenantsIssueIsOutOfReachOfACommand() {
    return Stream.of(
            new String[] {"resolve", "Issue #%d not found."},
            new String[] {"issue", "Issue #%d not found in default project."})
        .map(
            row ->
                dynamicTest(
                    String.join(" ", row),
                    () -> anotherTenantsIssueIsOutOfReachOfACommand(row[0], row[1])));
  }

  private void anotherTenantsIssueIsOutOfReachOfACommand(String subcommand, String answer) {
    Map<String, Object> reply = command(slash("T0ALPHA", subcommand + " " + beta.issueId()));

    assertThat(reply.get("text")).isEqualTo(answer.formatted(beta.issueId()));
    assertThat(status(beta)).isEqualTo("unresolved");
  }

  @Test
  void unknownSubcommandPointsToHelp() {
    assertThat(command(slash("T0ALPHA", "bogus")).get("text"))
        .isEqualTo("Unknown subcommand `bogus`. Try `/arguslog help`.");
  }

  @Test
  void unknownWorkspaceIsToldToInstallTheApp() {
    assertThat(command(slash("T0NOPE", "issues")).get("text"))
        .isEqualTo(
            "This Slack workspace isn't connected to an Arguslog org. Install the app from the"
                + " Arguslog dashboard → Integrations → Slack.");
  }

  @TestFactory
  Stream<DynamicTest> wrongSignatureIsRefused() {
    return Stream.of(COMMANDS, INTERACTIVITY)
        .map(value -> dynamicTest(value, () -> wrongSignatureIsRefused(value)));
  }

  private void wrongSignatureIsRefused(String path) {
    String raw = slash("T0ALPHA", "issues");
    Http caller = new SlackSigner("another-generated-secret").signed(api.anonymous(), raw);

    Replies.assertEmpty(caller.send("POST", path, raw), 401);
  }

  @TestFactory
  Stream<DynamicTest> staleTimestampIsRefused() {
    return Stream.of(COMMANDS, INTERACTIVITY)
        .map(value -> dynamicTest(value, () -> staleTimestampIsRefused(value)));
  }

  private void staleTimestampIsRefused(String path) {
    String raw = slash("T0ALPHA", "issues");
    Http caller = signer.signed(api.anonymous(), raw, Instant.now().minus(Duration.ofMinutes(10)));

    Replies.assertEmpty(caller.send("POST", path, raw), 401);
  }

  @Test
  void unsignedCommandIsRefused() {
    Http caller = api.anonymous().header("Content-Type", "application/x-www-form-urlencoded");

    Replies.assertEmpty(caller.send("POST", COMMANDS, slash("T0ALPHA", "issues")), 401);
  }

  @Test
  void buttonClickResolvesTheIssueAndConfirmsOnTheResponseUrl() {
    Tenant delta = Tenant.create(api, "delta");
    connect(delta, "T0DELTA");
    try (LocalHttpSink sink = new LocalHttpSink()) {
      Reply reply = click("T0DELTA", delta.issueId(), sink);

      Replies.assertEmpty(reply, 200);
      assertThat(sink.awaitBody(Duration.ofSeconds(10)))
          .isEqualTo(confirmation("✅ Resolved issue #" + delta.issueId() + "."));
      assertThat(status(delta)).isEqualTo("resolved");
    }
  }

  @Test
  void buttonClickCannotTouchAnotherTenantsIssue() {
    try (LocalHttpSink sink = new LocalHttpSink()) {
      Replies.assertEmpty(click("T0ALPHA", beta.issueId(), sink), 200);

      assertThat(sink.awaitBody(Duration.ofSeconds(10)))
          .isEqualTo(confirmation("Issue #" + beta.issueId() + " not found."));
      assertThat(status(beta)).isEqualTo("unresolved");
    }
  }

  @Test
  void buttonClickOfAnUnknownWorkspaceIsAnsweredInline() {
    Reply reply = signedPost(INTERACTIVITY, payload("{\"team\":{\"id\":\"T0NOPE\"}}"));

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.object())
        .isEqualTo(Map.of("text", "This workspace is no longer connected to Arguslog."));
  }

  @Test
  void interactivityWithoutPayloadIsABadRequest() {
    Replies.assertEmpty(signedPost(INTERACTIVITY, "other=1"), 400);
  }

  @Test
  void secondOrganisationTakesOverAWorkspaceThatIsAlreadyConnected() {
    Tenant first = Tenant.create(api, "first");
    Tenant second = Tenant.create(api, "second");
    connect(first, "T0SHARED");

    connect(second, "T0SHARED");

    assertThat(api.as(first.owner()).get(workspaces(first)).objects()).isEmpty();
    assertThat(command(slash("T0SHARED", "issues")).get("text")).isEqualTo("Issues in second-org");
  }

  @Test
  void workspaceCannotPointAtAnotherTenantsProject() {
    Reply reply =
        api.as(alpha.owner()).post(workspaces(alpha), workspaceBody("T0OTHER", beta.projectId()));

    assertThat(reply.status()).isEqualTo(400);
    assertThat(reply.object())
        .containsEntry("title", "Invalid project for workspace")
        .containsEntry("detail", "project " + beta.projectId() + " does not belong to this org")
        .containsEntry("status", BigDecimal.valueOf(400));
  }

  private static void connect(Tenant tenant, String teamId) {
    Reply reply =
        api.as(tenant.owner()).post(workspaces(tenant), workspaceBody(teamId, tenant.projectId()));
    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
  }

  private static String workspaces(Tenant tenant) {
    return tenant.org() + "/integrations/slack/workspaces";
  }

  private static String workspaceBody(String teamId, long projectId) {
    return "{\"slackTeamId\":\"%s\",\"slackTeamName\":\"Team\",\"botToken\":\"xoxb-generated-for-test\",\"defaultProjectId\":%d}"
        .formatted(teamId, projectId);
  }

  private static String slash(String teamId, String text) {
    return "team_id=" + teamId + "&command=%2Farguslog&text=" + encode(text);
  }

  private static String payload(String json) {
    return "payload=" + encode(json);
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static Reply signedPost(String path, String raw) {
    return signer.signed(api.anonymous(), raw).send("POST", path, raw);
  }

  private static Map<String, Object> command(String raw) {
    Reply reply = signedPost(COMMANDS, raw);
    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    return reply.object();
  }

  private static Reply click(String teamId, long issueId, LocalHttpSink sink) {
    String json =
        "{\"team\":{\"id\":\"%s\"},\"response_url\":\"%s\",\"actions\":[{\"action_id\":\"resolve:%d\"}]}"
            .formatted(teamId, sink.url(), issueId);
    return signedPost(INTERACTIVITY, payload(json));
  }

  private static String confirmation(String text) {
    return "{\"response_type\":\"ephemeral\",\"replace_original\":false,\"text\":\"" + text + "\"}";
  }

  private static String issueUrl(Tenant tenant, String name) {
    return "http://localhost:5173/orgs/%s-org/projects/%d/issues/%d"
        .formatted(name, tenant.projectId(), tenant.issueId());
  }

  private static String status(Tenant tenant) {
    return api.database().value("SELECT status FROM issues WHERE id = " + tenant.issueId());
  }
}

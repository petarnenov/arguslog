package org.arguslog.api.slack.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Supplier;
import org.arguslog.api.application.IssueTriageUseCase;
import org.arguslog.api.domain.Issue;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.arguslog.api.slack.application.port.SlackWorkspaceRepository;
import org.arguslog.api.slack.domain.SlackWorkspace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SlackInteractivityControllerTest {

  private static final JsonMapper MAPPER = new JsonMapper();

  private final SlackWorkspaceRepository workspaces = mock(SlackWorkspaceRepository.class);
  private final IssueTriageUseCase triage = mock(IssueTriageUseCase.class);
  private final ScopeRecorder organization = new ScopeRecorder();
  private final List<String> posted = new ArrayList<>();
  private final List<OptionalLong> scopeOfTriage = new ArrayList<>();

  private HttpServer responseUrl;
  private SlackInteractivityController controller;

  @BeforeEach
  void setUp() throws IOException {
    responseUrl = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    responseUrl.createContext(
        "/",
        exchange -> {
          posted.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    responseUrl.start();
    controller =
        new SlackInteractivityController(
            workspaces, triage, MAPPER, organization, HttpClient.newHttpClient());
  }

  @AfterEach
  void tearDown() {
    responseUrl.stop(0);
  }

  @Test
  void extractPayloadFieldUrlDecodesTheJsonBlob() {
    String body = "payload=%7B%22type%22%3A%22block_actions%22%7D";

    assertThat(SlackInteractivityController.extractPayloadField(body))
        .isEqualTo("{\"type\":\"block_actions\"}");
  }

  @Test
  void extractPayloadFieldReturnsNullWhenMissing() {
    assertThat(SlackInteractivityController.extractPayloadField("token=x&flag&other=y")).isNull();
  }

  @Test
  void extractPayloadFieldReturnsNullForEmptyBody() {
    assertThat(SlackInteractivityController.extractPayloadField("")).isNull();
    assertThat(SlackInteractivityController.extractPayloadField(null)).isNull();
  }

  @Test
  void requestTheFilterDidNotVerifyIs401() {
    HttpResponse<String> response =
        controller.handle(HttpRequest.POST(SlackSignatureFilter.INTERACTIVITY_PATH, "payload={}"));

    assertThat((Object) response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
    verifyNoInteractions(workspaces, triage);
  }

  @Test
  void bodyWithoutAReadablePayloadIsABadRequest() {
    for (String body : List.of("token=x", "payload=%7Bnot-json")) {
      assertThat((Object) controller.handle(verified(body)).getStatus())
          .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    verifyNoInteractions(workspaces, triage);
  }

  @Test
  void unknownWorkspaceIsToldInline() {
    when(workspaces.findActiveByTeamId("T1")).thenReturn(Optional.empty());

    HttpResponse<String> response = click("resolve:42");

    assertThat((Object) response.getStatus()).isEqualTo(HttpStatus.OK);
    assertThat(response.body())
        .isEqualTo("{\"text\":\"This workspace is no longer connected to Arguslog.\"}");
    verifyNoInteractions(triage);
    assertThat(posted).isEmpty();
  }

  @Test
  void resolveActsInsideTheOrganizationOfTheWorkspaceOnly() {
    connected(101L);
    triageFinds(Issue.Status.RESOLVED);

    HttpResponse<String> response = click("resolve:42");

    assertThat((Object) response.getStatus()).isEqualTo(HttpStatus.OK);
    assertThat(response.body()).isNull();
    verify(triage).updateStatus(5L, 101L, 42L, Issue.Status.RESOLVED);
    assertThat(scopeOfTriage).containsExactly(OptionalLong.of(5));
    assertThat(organization.id()).isEmpty();
    assertPosted("✅ Resolved issue #42.");
  }

  @Test
  void ignoreMarksTheIssueIgnored() {
    connected(101L);
    triageFinds(Issue.Status.IGNORED);

    click("ignore:42");

    verify(triage).updateStatus(5L, 101L, 42L, Issue.Status.IGNORED);
    assertThat(scopeOfTriage).containsExactly(OptionalLong.of(5));
    assertPosted("🔕 Ignored issue #42.");
  }

  @Test
  void issueOutsideTheWorkspaceIsReportedAsNotFound() {
    connected(101L);

    click("resolve:999");

    assertPosted("Issue #999 not found.");
  }

  @Test
  void unknownActionIsNamed() {
    connected(101L);

    click("delete:42");

    verifyNoInteractions(triage);
    assertPosted("Unknown action `delete`.");
  }

  @Test
  void urlButtonAndMalformedActionIdsSayNothing() {
    connected(101L);

    for (String actionId : List.of("open:42", "resolve", "resolve:abc", "")) {
      assertThat((Object) click(actionId).getStatus()).isEqualTo(HttpStatus.OK);
    }

    verifyNoInteractions(triage);
    assertThat(posted).isEmpty();
  }

  @Test
  void workspaceWithoutADefaultProjectAsksForOne() {
    connected(null);

    click("resolve:42");

    verifyNoInteractions(triage);
    assertPosted("⚠️ No default project set for this workspace — pick one in the dashboard.");
  }

  @Test
  void clickWithoutAResponseUrlStillActs() {
    connected(101L);
    triageFinds(Issue.Status.RESOLVED);

    controller.handle(verified(form("resolve:42", "")));

    verify(triage).updateStatus(5L, 101L, 42L, Issue.Status.RESOLVED);
    assertThat(posted).isEmpty();
  }

  @Test
  void unreachableResponseUrlStillAcknowledgesTheClick() throws IOException {
    connected(101L);
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }

    HttpResponse<String> response =
        controller.handle(verified(form("resolve:42", "http://127.0.0.1:" + closedPort)));

    assertThat((Object) response.getStatus()).isEqualTo(HttpStatus.OK);
  }

  @Test
  void interruptedConfirmationKeepsTheThreadInterrupted() throws Exception {
    connected(101L);
    HttpClient interrupted = mock(HttpClient.class);
    when(interrupted.send(any(), any())).thenThrow(new InterruptedException());
    var interruptedController =
        new SlackInteractivityController(workspaces, triage, MAPPER, organization, interrupted);

    HttpResponse<String> response =
        interruptedController.handle(verified(form("resolve:42", "http://127.0.0.1/")));

    assertThat((Object) response.getStatus()).isEqualTo(HttpStatus.OK);
    assertThat(Thread.interrupted()).isTrue();
  }

  private HttpResponse<String> click(String actionId) {
    String url = "http://127.0.0.1:" + responseUrl.getAddress().getPort() + "/response";
    return controller.handle(verified(form(actionId, url)));
  }

  private static String form(String actionId, String url) {
    String payload =
        MAPPER.writeValueAsString(
            Map.of(
                "team", Map.of("id", "T1"),
                "actions", List.of(Map.of("action_id", actionId)),
                "response_url", url));
    return "payload=" + URLEncoder.encode(payload, StandardCharsets.UTF_8);
  }

  // What SlackSignatureFilter leaves on a request whose signature it accepted.
  private static HttpRequest<?> verified(String body) {
    MutableHttpRequest<String> request =
        HttpRequest.POST(SlackSignatureFilter.INTERACTIVITY_PATH, body);
    request.setAttribute(
        SlackSignatureFilter.class.getName() + ".body", body.getBytes(StandardCharsets.UTF_8));
    return request;
  }

  private void connected(Long defaultProjectId) {
    when(workspaces.findActiveByTeamId("T1"))
        .thenReturn(
            Optional.of(
                new SlackWorkspace(
                    7L,
                    "T1",
                    "Acme",
                    "xoxb-tok",
                    5L,
                    defaultProjectId,
                    null,
                    Instant.EPOCH,
                    null,
                    null,
                    null)));
  }

  private void triageFinds(Issue.Status status) {
    when(triage.updateStatus(5L, 101L, 42L, status))
        .thenAnswer(
            call -> {
              scopeOfTriage.add(organization.id());
              return Optional.of(
                  new Issue(
                      42L,
                      101L,
                      "fp",
                      status,
                      Issue.Level.ERROR,
                      "boom",
                      null,
                      Instant.EPOCH,
                      Instant.EPOCH,
                      1L,
                      null));
            });
  }

  private void assertPosted(String text) {
    assertThat(posted).hasSize(1);
    assertThat(MAPPER.readTree(posted.getFirst()))
        .isEqualTo(
            MAPPER.valueToTree(
                Map.of("response_type", "ephemeral", "replace_original", false, "text", text)));
  }

  private static final class ScopeRecorder implements CurrentOrganization {

    private OptionalLong current = OptionalLong.empty();

    @Override
    public OptionalLong id() {
      return current;
    }

    @Override
    public <T> T runAs(long orgId, Supplier<T> work) {
      OptionalLong previous = current;
      current = OptionalLong.of(orgId);
      try {
        return work.get();
      } finally {
        current = previous;
      }
    }
  }
}

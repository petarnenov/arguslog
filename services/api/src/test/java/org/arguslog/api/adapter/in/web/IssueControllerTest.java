package org.arguslog.api.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.application.CursorCodec.InvalidCursorException;
import org.arguslog.api.application.GetIssueUseCase;
import org.arguslog.api.application.IssueTriageUseCase;
import org.arguslog.api.application.ListIssueEventsUseCase;
import org.arguslog.api.application.ListIssuesUseCase;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.domain.Event;
import org.arguslog.api.domain.Issue;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class IssueControllerTest {

  private static final long PROJECT_ID = 101L;
  private static final long ORG_ID = 1L;
  private static final String ROUTE = "/api/v1/projects/101/issues";

  private static ApiWebServer api;
  private static ListIssuesUseCase listIssues;
  private static GetIssueUseCase getIssue;
  private static ListIssueEventsUseCase listEvents;
  private static IssueTriageUseCase triage;

  private final Person member = ApiWebServer.person("member");

  @BeforeAll
  static void start() {
    api =
        ApiWebServer.start(
            ListIssuesUseCase.class,
            GetIssueUseCase.class,
            ListIssueEventsUseCase.class,
            IssueTriageUseCase.class);
    listIssues = api.mock(ListIssuesUseCase.class);
    getIssue = api.mock(GetIssueUseCase.class);
    listEvents = api.mock(ListIssueEventsUseCase.class);
    triage = api.mock(IssueTriageUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    api.ownProject(PROJECT_ID, ORG_ID);
    api.joinOrganization(member.id(), ORG_ID);
  }

  @Test
  void returnsPaginatedEnvelope() {
    when(listIssues.list(any()))
        .thenReturn(new ListIssuesUseCase.Page(List.of(sampleIssue(7L)), Optional.of("Mi4yLjI=")));

    Reply reply = api.as(member).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.contentType()).startsWith("application/json");
    assertThat(data(reply)).hasSize(1);
    assertThat(data(reply).get(0))
        .containsEntry("id", BigDecimal.valueOf(7))
        .containsEntry("projectId", BigDecimal.valueOf(101))
        .containsEntry("fingerprint", "fp-x")
        .containsEntry("status", "unresolved")
        .containsEntry("level", "error")
        .containsEntry("title", "TypeError: x")
        .containsEntry("culprit", "render at app.js:42")
        .containsEntry("occurrenceCount", BigDecimal.valueOf(3));
    assertThat(page(reply)).containsEntry("next", "Mi4yLjI=");
  }

  @Test
  void omitsNextWhenLastPage() {
    when(listIssues.list(any()))
        .thenReturn(new ListIssuesUseCase.Page(List.of(), Optional.empty()));

    Reply reply = api.as(member).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(data(reply)).isEmpty();
    assertThat(page(reply).get("next")).isNull();
  }

  @Test
  void invalidCursorIsRejectedAsProblemJson() {
    when(listIssues.list(any())).thenThrow(new InvalidCursorException("cursor missing separator"));

    Reply reply = api.as(member).get(ROUTE + "?cursor=garbage");

    assertProblemTitled(reply, 400, "Invalid cursor");
  }

  @Test
  void invalidStatusIsRejectedAsProblemJson() {
    Reply reply = api.as(member).get(ROUTE + "?status=bogus");

    assertProblemTitled(reply, 400, "Invalid filter");
  }

  @Test
  void invalidLevelIsRejectedAsProblemJson() {
    Reply reply = api.as(member).get(ROUTE + "?level=critical");

    assertProblemTitled(reply, 400, "Invalid filter");
  }

  @Test
  void assigneeMeFiltersByTheCallersOwnUserId() {
    when(listIssues.list(any()))
        .thenReturn(new ListIssuesUseCase.Page(List.of(), Optional.empty()));

    Reply reply = api.as(member).get(ROUTE + "?assignee=ME");

    assertThat(reply.status()).isEqualTo(200);
    verify(listIssues)
        .list(
            argThat(
                query ->
                    query
                        .assignee()
                        .equals(
                            Optional.of(new ListIssuesUseCase.AssigneeFilter.User(member.id())))));
  }

  @Test
  void invalidAssigneeIsRejectedWithTheFixedExplanation() {
    Reply reply = api.as(member).get(ROUTE + "?assignee=bob");

    assertProblemTitled(reply, 400, "Invalid filter");
    assertThat(reply.object().get("detail"))
        .isEqualTo(
            "query parameter 'assignee'='bob' is invalid: must be a user UUID, 'me', 'none', or"
                + " omitted");
    verifyNoInteractions(listIssues);
  }

  @Test
  void issueDetailReturnsTheRow() {
    when(getIssue.get(PROJECT_ID, 7L)).thenReturn(Optional.of(sampleIssue(7L)));

    Reply reply = api.as(member).get(ROUTE + "/7");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.object())
        .containsEntry("id", BigDecimal.valueOf(7))
        .containsEntry("projectId", BigDecimal.valueOf(101))
        .containsEntry("title", "TypeError: x");
  }

  @Test
  void unknownIssueIs404ProblemJson() {
    when(getIssue.get(PROJECT_ID, 999L)).thenReturn(Optional.empty());

    Reply reply = api.as(member).get(ROUTE + "/999");

    assertProblemTitled(reply, 404, "Not found");
  }

  @Test
  void issueEventsReturnsEnvelopeWithPayloadPassedThrough() {
    UUID eventId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    Event event =
        new Event(
            eventId,
            7L,
            PROJECT_ID,
            Instant.parse("2026-05-05T12:00:00Z"),
            JsonMapper.shared().readTree("{\"level\":\"error\",\"message\":\"boom\"}"));
    when(getIssue.get(PROJECT_ID, 7L)).thenReturn(Optional.of(sampleIssue(7L)));
    when(listEvents.list(any()))
        .thenReturn(new ListIssueEventsUseCase.Page(List.of(event), Optional.empty()));

    Reply reply = api.as(member).get(ROUTE + "/7/events");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(data(reply)).hasSize(1);
    assertThat(data(reply).get(0))
        .containsEntry("id", eventId.toString())
        .containsEntry("issueId", BigDecimal.valueOf(7))
        .containsEntry("projectId", BigDecimal.valueOf(101))
        .containsEntry("payload", Map.of("level", "error", "message", "boom"));
    assertThat(page(reply).get("next")).isNull();
  }

  @Test
  void issueEventsForUnknownIssueIs404() {
    when(getIssue.get(PROJECT_ID, 999L)).thenReturn(Optional.empty());
    when(listEvents.list(any()))
        .thenReturn(new ListIssueEventsUseCase.Page(List.of(), Optional.empty()));

    Reply reply = api.as(member).get(ROUTE + "/999/events");

    assertProblemTitled(reply, 404, "Not found");
  }

  @Test
  void statusChangeIsForwardedForTheProjectsOrganization() {
    when(triage.updateStatus(ORG_ID, PROJECT_ID, 7L, Issue.Status.RESOLVED))
        .thenReturn(Optional.of(sampleIssue(7L)));

    Reply reply = api.as(member).patch(ROUTE + "/7", "{\"status\":\"resolved\"}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("id", BigDecimal.valueOf(7));
  }

  @Test
  void statusChangeWithoutAStatusIsRejected() {
    Reply reply = api.as(member).patch(ROUTE + "/7", "{}");

    assertProblemTitled(reply, 400, "Invalid filter");
  }

  @Test
  void aNullAssigneeUnassigns() {
    when(triage.updateAssignee(ORG_ID, PROJECT_ID, 7L, null))
        .thenReturn(Optional.of(sampleIssue(7L)));

    Reply reply = api.as(member).patch(ROUTE + "/7/assignee", "{\"userId\":null}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("id", BigDecimal.valueOf(7));
  }

  @Test
  void aiAnalysisIsForwardedToTriage() {
    when(triage.attachAiAnalysis(ORG_ID, PROJECT_ID, 7L, "root cause", "model-a"))
        .thenReturn(Optional.of(sampleIssue(7L)));

    Reply reply =
        api.as(member)
            .patch(ROUTE + "/7/ai-analysis", "{\"analysis\":\"root cause\",\"model\":\"model-a\"}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("id", BigDecimal.valueOf(7));
  }

  private static void assertProblemTitled(Reply reply, int status, String title) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(status);
    assertThat(reply.contentType()).isEqualTo("application/problem+json");
    assertThat(reply.object()).containsEntry("title", title);
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> data(Reply reply) {
    return (List<Map<String, Object>>) reply.object().get("data");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> page(Reply reply) {
    return (Map<String, Object>) reply.object().get("page");
  }

  private static Issue sampleIssue(long id) {
    return new Issue(
        id,
        PROJECT_ID,
        "fp-x",
        Issue.Status.UNRESOLVED,
        Issue.Level.ERROR,
        "TypeError: x",
        "render at app.js:42",
        Instant.parse("2026-05-05T10:00:00Z"),
        Instant.parse("2026-05-05T11:00:00Z"),
        3L,
        null);
  }
}

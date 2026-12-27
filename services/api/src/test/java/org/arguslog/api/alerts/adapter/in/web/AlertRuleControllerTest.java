package org.arguslog.api.alerts.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.arguslog.api.alerts.application.AlertRuleUseCase;
import org.arguslog.api.alerts.application.AlertRuleUseCase.InvalidAlertRuleException;
import org.arguslog.api.alerts.domain.AlertRule;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.security.domain.PatScope;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class AlertRuleControllerTest {

  private static final String BASE = "/api/v1/projects/101/alert-rules";
  private static final String MINIMAL_BODY =
      "{\"name\":\"x\",\"conditions\":{},\"actions\":{\"destinationIds\":[1]}}";

  private static ApiWebServer api;
  private static AlertRuleUseCase useCase;

  private final Person member = ApiWebServer.person("member");
  private final ObjectMapper mapper = new ObjectMapper();

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(AlertRuleUseCase.class);
    useCase = api.mock(AlertRuleUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    api.ownProject(101, 1);
    api.joinOrganization(member.id(), 1);
  }

  @Test
  void listReturnsTheRules() {
    when(useCase.list(101L)).thenReturn(List.of(sample(7L, "fatals")));

    Reply reply = caller().get(BASE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects()).hasSize(1);
    assertThat(reply.objects().getFirst())
        .containsEntry("id", new BigDecimal(7))
        .containsEntry("name", "fatals")
        .containsEntry("throttleSeconds", new BigDecimal(300))
        .containsEntry("enabled", true)
        .containsEntry("conditions", Map.of("level", Map.of("in", List.of("fatal"))))
        .containsEntry("actions", Map.of("destinationIds", List.of(BigDecimal.ONE)));
  }

  @Test
  void postCreatesAndReturns201() {
    when(useCase.create(eq(101L), eq("fatals"), any(), any(), eq(300), eq(true)))
        .thenReturn(sample(7L, "fatals"));

    Reply reply =
        caller()
            .post(
                BASE,
                """
                { "name": "fatals",
                  "conditions": {"level":{"in":["fatal"]}},
                  "actions":    {"destinationIds":[1]},
                  "throttleSeconds": 300,
                  "enabled": true }
                """);

    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    assertThat(reply.header("location")).isEqualTo("7");
    assertThat(reply.object())
        .containsEntry("id", new BigDecimal(7))
        .containsEntry("name", "fatals");
  }

  @Test
  void postOmittingOptionalFieldsAppliesDefaults() {
    when(useCase.create(eq(101L), eq("x"), any(), any(), eq(300), eq(true)))
        .thenReturn(sample(7L, "x"));

    Reply reply = caller().post(BASE, MINIMAL_BODY);

    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    verify(useCase).create(eq(101L), eq("x"), any(), any(), eq(300), eq(true));
  }

  @Test
  void invalidRuleSurfacesAsProblemJson() {
    when(useCase.create(anyLong(), anyString(), any(), any(), anyInt(), anyBoolean()))
        .thenThrow(new InvalidAlertRuleException("conditions.level.in entries must be one of …"));

    Reply reply =
        caller()
            .post(
                BASE,
                """
                { "name": "x",
                  "conditions": {"level":{"in":["critical"]}},
                  "actions": {"destinationIds":[1]} }
                """);

    assertThat(reply.status()).isEqualTo(400);
    assertThat(reply.contentType()).isEqualTo("application/problem+json");
    assertThat(reply.object()).containsEntry("title", "Invalid alert rule");
  }

  @Test
  void unreadableJsonIsAFixedProblem() {
    assertMalformed(caller().post(BASE, "{\"name\": secret-fragment"));
  }

  @Test
  void missingPayloadIsAFixedProblem() {
    assertMalformed(caller().header("Content-Type", "application/json").send("POST", BASE, null));
  }

  @Test
  void textWhereAnObjectBelongsIsAFixedProblem() {
    assertMalformed(
        caller().post(BASE, "{\"name\":\"x\",\"conditions\":{\"level\":\"secret-fragment\"}}"));
  }

  @Test
  void textWhereANumberBelongsIsAFixedProblem() {
    assertMalformed(
        caller().put(BASE + "/7", "{\"name\":\"x\",\"throttleSeconds\":\"secret-fragment\"}"));
  }

  private void assertMalformed(Reply reply) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(400);
    assertThat(reply.object())
        .as(reply.body())
        .containsEntry("title", "Malformed alert rule payload")
        .containsEntry(
            "detail",
            "request body does not match the alert rule schema — see the OpenAPI spec for"
                + " AlertRuleRequest");
    assertThat(reply.body()).doesNotContain("secret-fragment", "Exception");
    verifyNoInteractions(useCase);
  }

  @Test
  void unreadablePathVariableIsNotReportedAsAPayloadProblem() {
    Reply reply = caller().put("/api/v1/projects/101/alert-rules/seven", MINIMAL_BODY);

    assertThat(reply.status()).as(reply.body()).isEqualTo(400);
    assertThat(reply.body()).doesNotContain("Malformed alert rule payload");
    verifyNoInteractions(useCase);
  }

  @Test
  void getOneReturnsTheRow() {
    when(useCase.get(101L, 7L)).thenReturn(Optional.of(sample(7L, "fatals")));

    Reply reply = caller().get(BASE + "/7");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("id", new BigDecimal(7));
  }

  @Test
  void getOneIs404WhenMissing() {
    when(useCase.get(101L, 999L)).thenReturn(Optional.empty());

    Replies.assertNotFound(caller().get(BASE + "/999"), 999, BASE + "/999");
  }

  @Test
  void putUpdatesAndReturns200() {
    when(useCase.update(eq(101L), eq(7L), eq("renamed"), any(), any(), eq(600), eq(false)))
        .thenReturn(Optional.of(sampleWith(7L, "renamed", 600, false)));

    Reply reply =
        caller()
            .put(
                BASE + "/7",
                """
                { "name": "renamed",
                  "conditions": {},
                  "actions": {"destinationIds":[1]},
                  "throttleSeconds": 600,
                  "enabled": false }
                """);

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object())
        .containsEntry("name", "renamed")
        .containsEntry("throttleSeconds", new BigDecimal(600))
        .containsEntry("enabled", false);
  }

  @Test
  void putIs404WhenMissing() {
    when(useCase.update(eq(101L), eq(999L), eq("x"), any(), any(), eq(300), eq(true)))
        .thenReturn(Optional.empty());

    Replies.assertNotFound(caller().put(BASE + "/999", MINIMAL_BODY), 999, BASE + "/999");
  }

  @Test
  void deleteReturns204() {
    when(useCase.delete(101L, 7L)).thenReturn(true);

    Replies.assertEmpty(caller().delete(BASE + "/7"), 204);
  }

  @Test
  void deleteIs404WhenMissing() {
    when(useCase.delete(101L, 999L)).thenReturn(false);

    Replies.assertNotFound(caller().delete(BASE + "/999"), 999, BASE + "/999");
  }

  @Test
  void postWithPatLackingAlertsWriteIs403() {
    Reply reply = token(PatScope.ALERTS_READ).post(BASE, MINIMAL_BODY);

    assertThat(reply.status()).isEqualTo(403);
    verifyNoInteractions(useCase);
  }

  @Test
  void putWithPatLackingAlertsWriteIs403() {
    Reply reply = token(PatScope.ALERTS_READ).put(BASE + "/7", MINIMAL_BODY);

    assertThat(reply.status()).isEqualTo(403);
    verifyNoInteractions(useCase);
  }

  @Test
  void deleteWithPatLackingAlertsWriteIs403() {
    Reply reply = token(PatScope.ISSUES_READ).delete(BASE + "/7");

    assertThat(reply.status()).isEqualTo(403);
    verifyNoInteractions(useCase);
  }

  private Http caller() {
    return api.as(member);
  }

  private Http token(PatScope scope) {
    return api.asToken(member.id(), scope);
  }

  private AlertRule sample(long id, String name) {
    return sampleWith(id, name, 300, true);
  }

  private AlertRule sampleWith(long id, String name, int throttle, boolean enabled) {
    return new AlertRule(
        id,
        101L,
        name,
        mapper.readTree("{\"level\":{\"in\":[\"fatal\"]}}"),
        mapper.readTree("{\"destinationIds\":[1]}"),
        throttle,
        enabled,
        Instant.parse("2026-05-05T12:00:00Z"));
  }
}

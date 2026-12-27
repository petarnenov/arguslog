package org.arguslog.api.alerts.userrouting.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.alerts.userrouting.application.UserAlertRoutingService;
import org.arguslog.api.alerts.userrouting.application.UserAlertRoutingService.UnknownDestinationException;
import org.arguslog.api.alerts.userrouting.application.port.UserAlertRoutingRepository.DuplicateRowException;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride;
import org.arguslog.api.alerts.userrouting.domain.UserAlertRoutingOverride.Mode;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UserAlertRoutingControllerTest {

  private static final String BASE = "/api/v1/orgs/1/me/alert-routing";

  private static ApiWebServer api;
  private static UserAlertRoutingService service;

  private final Person member = ApiWebServer.person("member");

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(UserAlertRoutingService.class);
    service = api.mock(UserAlertRoutingService.class);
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
  void listsTheRowsOfTheCaller() {
    when(service.listMine(1, member.id())).thenReturn(List.of(override(Mode.REPLACE)));

    Reply reply = caller().get(BASE);

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.objects().getFirst())
        .containsEntry("id", new BigDecimal(9))
        .containsEntry("orgId", BigDecimal.ONE)
        .containsEntry("userId", member.id().toString())
        .containsEntry("projectId", new BigDecimal(101))
        .containsEntry("destinationId", new BigDecimal(5))
        .containsEntry("mode", "replace")
        .containsEntry("createdAt", "1970-01-01T00:00:00Z");
  }

  @Test
  void createsForTheCallerWithTheDefaultMode() {
    when(service.create(eq(1L), eq(member.id()), isNull(), eq(5L), eq(Mode.ADDITIVE)))
        .thenReturn(override(Mode.ADDITIVE));

    Reply reply = caller().post(BASE, "{\"destinationId\":5}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    assertThat(reply.header("location")).isEqualTo("9");
    assertThat(reply.object()).containsEntry("mode", "additive");
  }

  @Test
  void createAndUpdateRefuseAMissingDestinationOrAnUnknownMode() {
    assertInvalid(caller().post(BASE, "{}"), "destinationId is required", BASE);
    assertInvalid(caller().patch(BASE + "/9", "{}"), "destinationId is required", BASE + "/9");
    String badMode = "{\"destinationId\":5,\"mode\":\"shout\"}";
    assertInvalid(caller().post(BASE, badMode), "mode must be 'additive' or 'replace'", BASE);
    assertInvalid(
        caller().patch(BASE + "/9", badMode), "mode must be 'additive' or 'replace'", BASE + "/9");
    verifyNoInteractions(service);
  }

  @Test
  void destinationOutsideTheOrganizationIs400() {
    when(service.create(anyLong(), any(), any(), anyLong(), any()))
        .thenThrow(new UnknownDestinationException(5));

    Replies.assertProblem(
        caller().post(BASE, "{\"destinationId\":5}"),
        400,
        "unknown-alert-destination",
        "Unknown alert destination",
        "destination 5 not found in this organization",
        BASE);
  }

  @Test
  void secondOverrideForTheSameScopeIsAConflict() {
    DuplicateRowException duplicate = new DuplicateRowException("override already exists");
    when(service.create(anyLong(), any(), any(), anyLong(), any())).thenThrow(duplicate);

    Replies.assertProblem(
        caller().post(BASE, "{\"destinationId\":5}"),
        409,
        "duplicate-alert-routing",
        "Duplicate alert routing override",
        "override already exists",
        BASE);
  }

  @Test
  void updatesTheRowOfTheCaller() {
    when(service.update(1, member.id(), 9, 101L, 5, Mode.REPLACE))
        .thenReturn(Optional.of(override(Mode.REPLACE)));

    Reply reply =
        caller().patch(BASE + "/9", "{\"projectId\":101,\"destinationId\":5,\"mode\":\"REPLACE\"}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("mode", "replace");
  }

  @Test
  void updateAndDeleteOfAnotherUsersRowAre404() {
    when(service.update(anyLong(), any(), anyLong(), any(), anyLong(), any()))
        .thenReturn(Optional.empty());
    when(service.delete(1, member.id(), 9)).thenReturn(false);

    Replies.assertNotFound(caller().patch(BASE + "/9", "{\"destinationId\":5}"), 9, BASE + "/9");
    Replies.assertNotFound(caller().delete(BASE + "/9"), 9, BASE + "/9");
  }

  @Test
  void deletesTheRowOfTheCaller() {
    when(service.delete(1, member.id(), 9)).thenReturn(true);

    Replies.assertEmpty(caller().delete(BASE + "/9"), 204);
    verify(service).delete(1, member.id(), 9);
  }

  private static void assertInvalid(Reply reply, String detail, String instance) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(400);
    assertThat(reply.object())
        .containsEntry("type", "https://arguslog.org/problems/invalid-routing-request")
        .containsEntry("detail", detail)
        .containsEntry("instance", instance);
  }

  private Http caller() {
    return api.as(member);
  }

  private UserAlertRoutingOverride override(Mode mode) {
    return new UserAlertRoutingOverride(9, 1, member.id(), 101L, 5, mode, Instant.EPOCH);
  }
}

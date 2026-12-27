package org.arguslog.api.admin.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.admin.application.AdminGrantService;
import org.arguslog.api.admin.application.port.AdminQueryPort;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AdminControllerTest {

  private static final UUID TARGET = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final String GRANT_ROUTE = "/api/v1/admin/users/" + TARGET + "/grant";

  private static ApiWebServer api;
  private static AdminQueryPort queries;
  private static AdminGrantService grants;

  private final Person admin = ApiWebServer.person("admin");

  @BeforeAll
  static void start() {
    api =
        ApiWebServer.start(
            Map.of("ARGUSLOG_PLATFORM_ADMINS", "admin@example.test"),
            AdminQueryPort.class,
            AdminGrantService.class);
    queries = api.mock(AdminQueryPort.class);
    grants = api.mock(AdminGrantService.class);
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
  void aGrantIsForwardedWithTheActingAdministrator() {
    Reply reply =
        api.as(admin).post(GRANT_ROUTE, "{\"tier\":\"gold\",\"months\":3,\"reason\":\"promo\"}");

    Replies.assertEmpty(reply, 204);
    verify(grants).grantToUser(TARGET, "gold", 3, "promo", admin.id(), "admin@example.test");
  }

  @Test
  void missingMonthsMeanAPermanentGrant() {
    Reply reply = api.as(admin).post(GRANT_ROUTE, "{\"tier\":\"gold\"}");

    Replies.assertEmpty(reply, 204);
    verify(grants).grantToUser(TARGET, "gold", 0, null, admin.id(), "admin@example.test");
  }

  @Test
  void nullMonthsMeanAPermanentGrant() {
    Reply reply =
        api.as(admin).post(GRANT_ROUTE, "{\"tier\":\"gold\",\"months\":null,\"reason\":null}");

    Replies.assertEmpty(reply, 204);
    verify(grants).grantToUser(TARGET, "gold", 0, null, admin.id(), "admin@example.test");
  }

  @Test
  void aRejectedGrantAnswersWithAFixedTextInsteadOfTheExceptionMessage() {
    doThrow(new IllegalArgumentException("Unknown tier 'x'.\nAllowed: silver, gold, platinum."))
        .when(grants)
        .grantToUser(TARGET, "x", 1, null, admin.id(), "admin@example.test");

    Reply reply = api.as(admin).post(GRANT_ROUTE, "{\"tier\":\"x\",\"months\":1}");

    Replies.assertProblem(
        reply,
        400,
        "admin-invalid",
        "Invalid admin request",
        "The admin request is invalid.",
        GRANT_ROUTE);
  }

  @Test
  void aNullGrantBodyIsRejected() {
    Reply reply = api.as(admin).post(GRANT_ROUTE, "null");

    assertThat(reply.status()).as(reply.body()).isEqualTo(400);
    verifyNoInteractions(grants);
  }

  @Test
  void aRevokeIsForwardedWithTheActingAdministrator() {
    Reply reply = api.as(admin).delete(GRANT_ROUTE);

    Replies.assertEmpty(reply, 204);
    verify(grants).revokeUser(TARGET, admin.id(), "admin@example.test");
  }

  @Test
  void aUserWhoIsNoPlatformAdministratorCannotGrantOrRevoke() {
    Person member = ApiWebServer.person("member");

    Reply granted = api.as(member).post(GRANT_ROUTE, "{\"tier\":\"gold\"}");
    Reply revoked = api.as(member).delete(GRANT_ROUTE);

    Replies.assertProblem(
        granted, 403, "admin-forbidden", "Forbidden", "Not a platform administrator.", GRANT_ROUTE);
    assertThat(revoked.status()).isEqualTo(403);
    verifyNoInteractions(grants);
  }

  @Test
  void anUnknownOrganizationIsAnOrgNotFoundProblem() {
    when(queries.getOrg(41L)).thenReturn(Optional.empty());

    Reply reply = api.as(admin).get("/api/v1/admin/orgs/41");

    Replies.assertProblem(
        reply,
        404,
        "org-not-found",
        "Org not found",
        "Organization 41 not found.",
        "/api/v1/admin/orgs/41");
  }

  @Test
  void theUserListClampsOffsetAndLimitAndPassesTheSearchOn() {
    when(queries.listUsers(any(), anyInt(), anyInt())).thenReturn(List.of());

    Reply reply = api.as(admin).get("/api/v1/admin/users?q=ali&offset=-5&limit=1000");

    assertPage(reply, 0, 200);
    verify(queries).listUsers("ali", 0, 200);
    verify(queries).countUsers("ali");
  }

  @Test
  void theOrganizationListFallsBackToTheDefaultLimit() {
    Reply reply = api.as(admin).get("/api/v1/admin/orgs?offset=50&limit=0");

    assertPage(reply, 50, 25);
    verify(queries).listOrgs(null, 50, 25);
  }

  @Test
  void theAuditLogStartsAtTheFirstPageOfTheDefaultSize() {
    Reply reply = api.as(admin).get("/api/v1/admin/audit");

    assertPage(reply, 0, 25);
    verify(queries).listAudit(0, 25);
  }

  private static void assertPage(Reply reply, int offset, int limit) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object())
        .containsEntry("offset", BigDecimal.valueOf(offset))
        .containsEntry("limit", BigDecimal.valueOf(limit));
  }
}

package org.arguslog.api.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.arguslog.api.application.MemberUseCase;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.domain.Member;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemberControllerTest {

  private static final long ORG_ID = 1L;
  private static final String ROUTE = "/api/v1/orgs/1/members";
  private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");

  private static ApiWebServer api;
  private static MemberUseCase members;

  private final Person owner = ApiWebServer.person("owner");

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(MemberUseCase.class);
    members = api.mock(MemberUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    api.joinOrganization(owner.id(), ORG_ID);
  }

  @Test
  void listReturnsAllMembers() {
    when(members.list(ORG_ID)).thenReturn(List.of(alice("owner")));

    Reply reply = api.as(owner).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects()).hasSize(1);
    assertThat(reply.objects().get(0))
        .containsEntry("userId", USER.toString())
        .containsEntry("email", "alice@example.com")
        .containsEntry("displayName", "Alice")
        .containsEntry("role", "owner")
        .containsEntry("addedAt", "2026-05-08T00:00:00Z")
        .containsEntry("pending", false);
  }

  @Test
  void listMarksUnseenUsersAsPending() {
    Member invited =
        new Member(
            USER,
            "invited@example.com",
            null,
            "member",
            Instant.parse("2026-05-13T00:00:00Z"),
            true);
    when(members.list(ORG_ID)).thenReturn(List.of(invited));

    Reply reply = api.as(owner).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects().get(0))
        .containsEntry("pending", true)
        .containsEntry("email", "invited@example.com");
  }

  @Test
  void listEmptyReturnsEmptyArray() {
    when(members.list(ORG_ID)).thenReturn(List.of());

    Reply reply = api.as(owner).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects()).isEmpty();
  }

  @Test
  void inviteAnswers201WithTheNewMembersId() {
    when(members.invite(owner.id(), ORG_ID, "alice@example.com", "member"))
        .thenReturn(alice("member"));

    Reply reply =
        api.as(owner).post(ROUTE, "{\"email\":\"alice@example.com\",\"role\":\"member\"}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    assertThat(reply.header("location")).isEqualTo(USER.toString());
    assertThat(reply.object()).containsEntry("userId", USER.toString());
  }

  @Test
  void roleChangeReturnsTheUpdatedMember() {
    when(members.changeRole(owner.id(), ORG_ID, USER, "admin")).thenReturn(alice("admin"));

    Reply reply = api.as(owner).patch(ROUTE + "/" + USER, "{\"role\":\"admin\"}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("role", "admin");
  }

  @Test
  void removeAnswers204AndDelegates() {
    Reply reply = api.as(owner).delete(ROUTE + "/" + USER);

    Replies.assertEmpty(reply, 204);
    verify(members).remove(owner.id(), ORG_ID, USER);
  }

  private static Member alice(String role) {
    return new Member(
        USER, "alice@example.com", "Alice", role, Instant.parse("2026-05-08T00:00:00Z"), false);
  }
}

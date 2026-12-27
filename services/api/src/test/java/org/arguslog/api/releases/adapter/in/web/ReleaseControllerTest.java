package org.arguslog.api.releases.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.domain.Issue;
import org.arguslog.api.releases.application.IssuesByReleaseUseCase;
import org.arguslog.api.releases.application.ReleaseUseCase;
import org.arguslog.api.releases.application.ReleaseUseCase.DuplicateReleaseException;
import org.arguslog.api.releases.application.ReleaseUseCase.InvalidReleaseException;
import org.arguslog.api.releases.application.ReleaseUseCase.ReleaseNotFoundException;
import org.arguslog.api.releases.domain.Release;
import org.arguslog.api.releases.domain.ReleaseInput;
import org.arguslog.api.security.domain.PatScope;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReleaseControllerTest {

  private static final long PROJECT_ID = 101L;
  private static final long ORG_ID = 1L;
  private static final String ROUTE = "/api/v1/projects/101/releases";
  private static final Instant NOON = Instant.parse("2026-05-05T12:00:00Z");
  private static final String DUPLICATE = "release version already exists for this project: 1.2.3";

  private static ApiWebServer api;
  private static ReleaseUseCase releases;
  private static IssuesByReleaseUseCase issuesByRelease;

  private final Person member = ApiWebServer.person("member");

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(ReleaseUseCase.class, IssuesByReleaseUseCase.class);
    releases = api.mock(ReleaseUseCase.class);
    issuesByRelease = api.mock(IssuesByReleaseUseCase.class);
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
  void listReturnsReleasesNewestFirst() {
    when(releases.list(PROJECT_ID))
        .thenReturn(
            List.of(
                release(2L, "1.0.1"),
                new Release(1L, PROJECT_ID, "1.0.0", Instant.parse("2026-05-05T11:00:00Z"))));

    Reply reply = api.as(member).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects())
        .extracting(row -> row.get("id"))
        .containsExactly(BigDecimal.valueOf(2), BigDecimal.valueOf(1));
    assertThat(reply.objects().get(0)).containsEntry("version", "1.0.1");
  }

  @Test
  void postCreatesAndReturns201() {
    stubCreate("1.2.3", release(7L, "1.2.3"));

    Reply reply = api.as(member).post(ROUTE, version("1.2.3"));

    assertThat(reply.status()).isEqualTo(201);
    assertThat(reply.header("location")).isEqualTo("7");
    assertThat(reply.object())
        .containsEntry("id", BigDecimal.valueOf(7))
        .containsEntry("version", "1.2.3");
    verify(releases).create(eq(PROJECT_ID), argThat(i -> "1.2.3".equals(i.version())));
  }

  @Test
  void postWithFullMetadataForwardsAllFields() {
    when(releases.create(eq(PROJECT_ID), any(ReleaseInput.class)))
        .thenReturn(
            new Release(
                8L,
                PROJECT_ID,
                "1.3.0",
                Instant.parse("2026-05-14T12:00:00Z"),
                Instant.parse("2026-05-14T10:00:00Z"),
                "abc1234",
                "main",
                "production",
                "ship notes"));

    Reply reply =
        api.as(member)
            .post(
                ROUTE,
                "{\"version\":\"1.3.0\",\"releasedAt\":\"2026-05-14T10:00:00Z\","
                    + "\"gitSha\":\"abc1234\",\"gitRef\":\"main\","
                    + "\"deployStage\":\"production\",\"changelog\":\"ship notes\"}");

    assertThat(reply.status()).isEqualTo(201);
    assertThat(reply.object())
        .containsEntry("gitSha", "abc1234")
        .containsEntry("deployStage", "production")
        .containsEntry("changelog", "ship notes");
    verify(releases)
        .create(
            PROJECT_ID,
            new ReleaseInput(
                "1.3.0",
                Instant.parse("2026-05-14T10:00:00Z"),
                "abc1234",
                "main",
                "production",
                "ship notes"));
  }

  @Test
  void blankVersionReturnsProblemBadRequest() {
    when(releases.create(eq(PROJECT_ID), argThat(i -> i != null && "  ".equals(i.version()))))
        .thenThrow(new InvalidReleaseException("version is required"));

    Reply reply = api.as(member).post(ROUTE, version("  "));

    Replies.assertProblem(
        reply, 400, "invalid-release", "Invalid release", "version is required", ROUTE);
  }

  @Test
  void duplicateVersionReturnsProblemConflict() {
    when(releases.create(eq(PROJECT_ID), any(ReleaseInput.class)))
        .thenThrow(new DuplicateReleaseException(DUPLICATE));

    Reply reply = api.as(member).post(ROUTE, version("1.2.3"));

    Replies.assertProblem(reply, 409, "duplicate-release", "Duplicate release", DUPLICATE, ROUTE);
  }

  @Test
  void renamingToATakenVersionReturnsProblemConflict() {
    when(releases.update(eq(PROJECT_ID), eq(7L), any(ReleaseInput.class)))
        .thenThrow(new DuplicateReleaseException(DUPLICATE));

    Reply reply = api.as(member).put(ROUTE + "/7", version("1.2.3"));

    Replies.assertProblem(
        reply, 409, "duplicate-release", "Duplicate release", DUPLICATE, ROUTE + "/7");
  }

  @Test
  void aNullBodyIsRejectedBeforeTheUseCase() {
    Reply reply = api.as(member).post(ROUTE, "null");

    assertThat(reply.status()).as(reply.body()).isEqualTo(400);
    verifyNoInteractions(releases);
  }

  @Test
  void getMissingReturns404() {
    when(releases.get(PROJECT_ID, 9999L)).thenReturn(Optional.empty());

    Reply reply = api.as(member).get(ROUTE + "/9999");

    Replies.assertNotFound(reply, 9999L, ROUTE + "/9999");
  }

  @Test
  void postWithPatLackingReleasesWriteIs403() {
    Reply reply = tokenWith(PatScope.ISSUES_READ).post(ROUTE, version("1.2.3"));

    assertForbidden(reply);
  }

  @Test
  void postWithPatHoldingReleasesWriteSucceeds() {
    stubCreate("1.2.3", release(7L, "1.2.3"));

    Reply reply = tokenWith(PatScope.RELEASES_WRITE).post(ROUTE, version("1.2.3"));

    assertThat(reply.status()).isEqualTo(201);
  }

  @Test
  void getReturnsTheRelease() {
    when(releases.get(PROJECT_ID, 7L)).thenReturn(Optional.of(release(7L, "1.2.3")));

    Reply reply = api.as(member).get(ROUTE + "/7");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.object()).containsEntry("version", "1.2.3");
  }

  @Test
  void putUpdatesReleaseVersion() {
    when(releases.update(
            eq(PROJECT_ID), eq(7L), argThat(i -> i != null && "2.0.0".equals(i.version()))))
        .thenReturn(release(7L, "2.0.0"));

    Reply reply = api.as(member).put(ROUTE + "/7", version("2.0.0"));

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.object())
        .containsEntry("id", BigDecimal.valueOf(7))
        .containsEntry("version", "2.0.0");
    verify(releases).update(eq(PROJECT_ID), eq(7L), argThat(i -> "2.0.0".equals(i.version())));
  }

  @Test
  void putUnknownReleaseReturns404() {
    when(releases.update(eq(PROJECT_ID), eq(9999L), any(ReleaseInput.class)))
        .thenThrow(new ReleaseNotFoundException("release 9999 does not exist in project 101"));

    Reply reply = api.as(member).put(ROUTE + "/9999", version("x"));

    Replies.assertProblem(
        reply,
        404,
        "release-not-found",
        "Release not found",
        "release 9999 does not exist in project 101",
        ROUTE + "/9999");
  }

  @Test
  void putWithPatLackingReleasesWriteIs403() {
    Reply reply = tokenWith(PatScope.ISSUES_READ).put(ROUTE + "/7", version("2.0.0"));

    assertForbidden(reply);
  }

  @Test
  void deleteReturns204() {
    when(releases.delete(PROJECT_ID, 7L)).thenReturn(true);

    Reply reply = api.as(member).delete(ROUTE + "/7");

    Replies.assertEmpty(reply, 204);
    verify(releases).delete(PROJECT_ID, 7L);
  }

  @Test
  void deleteUnknownReleaseReturns404() {
    when(releases.delete(PROJECT_ID, 9999L)).thenReturn(false);

    Reply reply = api.as(member).delete(ROUTE + "/9999");

    Replies.assertNotFound(reply, 9999L, ROUTE + "/9999");
  }

  @Test
  void deleteWithPatLackingReleasesWriteIs403() {
    Reply reply = tokenWith(PatScope.RELEASES_READ).delete(ROUTE + "/7");

    assertForbidden(reply);
  }

  @Test
  void issuesEndpointReturnsTheUseCaseList() {
    Issue issue =
        new Issue(
            42L,
            PROJECT_ID,
            "fp",
            Issue.Status.UNRESOLVED,
            Issue.Level.ERROR,
            "boom",
            null,
            Instant.parse("2026-05-05T10:00:00Z"),
            NOON,
            3L,
            null,
            7L,
            "v1.0.0");
    when(issuesByRelease.list(PROJECT_ID, 7L)).thenReturn(List.of(issue));

    Reply reply = api.as(member).get(ROUTE + "/7/issues");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects().get(0))
        .containsEntry("id", BigDecimal.valueOf(42))
        .containsEntry("firstSeenReleaseVersion", "v1.0.0")
        .containsEntry("occurrenceCount", BigDecimal.valueOf(3));
  }

  @Test
  void issuesEndpointReturns404WhenReleaseUnknown() {
    when(issuesByRelease.list(PROJECT_ID, 9999L))
        .thenThrow(
            new IssuesByReleaseUseCase.ReleaseNotFoundException(
                "release 9999 not found in project 101"));

    Reply reply = api.as(member).get(ROUTE + "/9999/issues");

    Replies.assertProblem(
        reply,
        404,
        "release-not-found",
        "Release not found",
        "release 9999 not found in project 101",
        ROUTE + "/9999/issues");
  }

  private Http tokenWith(PatScope scope) {
    return api.asToken(member.id(), scope);
  }

  private static void assertForbidden(Reply reply) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(403);
    verifyNoInteractions(releases);
  }

  private static void stubCreate(String version, Release created) {
    when(releases.create(eq(PROJECT_ID), argThat(i -> i != null && version.equals(i.version()))))
        .thenReturn(created);
  }

  private static Release release(long id, String version) {
    return new Release(id, PROJECT_ID, version, NOON);
  }

  private static String version(String version) {
    return "{\"version\":\"" + version + "\"}";
  }
}

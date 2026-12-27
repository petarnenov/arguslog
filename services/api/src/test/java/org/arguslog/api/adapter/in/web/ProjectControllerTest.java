package org.arguslog.api.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.arguslog.api.adapter.out.git.GitPublicClient;
import org.arguslog.api.adapter.out.git.GitPublicClient.BranchListResult;
import org.arguslog.api.application.ProjectUseCase;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.domain.GitProvider;
import org.arguslog.api.domain.Project;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ProjectControllerTest {

  private static final long ORG_ID = 1L;
  private static final long PROJECT_ID = 101L;
  private static final String ROUTE = "/api/v1/orgs/1/projects/101/git/branches";

  private static ApiWebServer api;
  private static ProjectUseCase projects;
  private static GitPublicClient git;

  private final Person member = ApiWebServer.person("member");

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(ProjectUseCase.class, GitPublicClient.class);
    projects = api.mock(ProjectUseCase.class);
    git = api.mock(GitPublicClient.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void linkedProject() {
    api.resetMocks();
    api.ownProject(PROJECT_ID, ORG_ID);
    api.joinOrganization(member.id(), ORG_ID);
    when(projects.get(ORG_ID, PROJECT_ID))
        .thenReturn(
            Optional.of(
                new Project(
                    PROJECT_ID,
                    ORG_ID,
                    "web",
                    "Web",
                    "javascript",
                    Instant.EPOCH,
                    GitProvider.GITHUB,
                    "acme/widgets")));
  }

  @Test
  void anUnknownRepositoryIsNotFound() {
    Reply reply = branchesAnswering(new BranchListResult.NotFound());

    assertProblem(
        reply,
        404,
        "git-repo-not-found",
        "github couldn't find repository \"acme/widgets\". Public repos only — private repos are not"
            + " yet supported.");
  }

  @Test
  void anExhaustedRateLimitSaysWhenToRetry() {
    Instant resetAt = Instant.parse("2030-01-01T00:00:00Z");

    Reply reply = branchesAnswering(new BranchListResult.RateLimited(resetAt));

    assertProblem(
        reply,
        429,
        "git-rate-limited",
        "github rate limit exhausted; try again at 2030-01-01T00:00:00Z");
    assertThat(reply.object())
        .containsEntry("provider", "github")
        .containsEntry("resetAt", "2030-01-01T00:00:00Z");
  }

  @Test
  void aTransportFailureIsABadGatewayNamingOnlyTheFixedCode() {
    Reply reply = branchesAnswering(new BranchListResult.TransportError("transport_error"));

    assertProblem(reply, 502, "git-upstream", "github upstream error: transport_error");
  }

  private Reply branchesAnswering(BranchListResult result) {
    when(git.listBranches(GitProvider.GITHUB, "acme/widgets")).thenReturn(result);
    return api.as(member).get(ROUTE);
  }

  private static void assertProblem(Reply reply, int status, String type, String detail) {
    assertThat(reply.status()).as(reply.toString()).isEqualTo(status);
    assertThat((String) reply.object().get("type")).endsWith("/" + type);
    assertThat(reply.object()).containsEntry("detail", detail);
  }
}

package org.arguslog.api.adapter.in.web.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.micronaut.core.propagation.MutablePropagatedContext;
import io.micronaut.http.HttpRequest;
import io.micronaut.web.router.RouteAttributes;
import io.micronaut.web.router.RouteMatch;
import io.micronaut.web.router.Router;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import org.arguslog.api.application.port.MembershipRepository;
import org.arguslog.api.application.port.ProjectRepository;
import org.arguslog.api.auth.application.PatUseCase;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.releases.application.ReleaseUseCase;
import org.arguslog.api.security.application.port.CurrentActor;
import org.arguslog.api.security.application.port.CurrentOrganization;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ProjectAccessFilterTest {

  private static final String ROUTE = "/api/v1/projects/101/releases";

  private static ApiWebServer api;
  private static ReleaseUseCase useCase;

  private final Person person = ApiWebServer.person("member");
  private final AtomicReference<OptionalLong> scope = new AtomicReference<>();

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(ReleaseUseCase.class);
    useCase = api.mock(ReleaseUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    when(useCase.list(anyLong()))
        .thenAnswer(
            call -> {
              scope.set(organizationInScope());
              return List.of();
            });
  }

  @Test
  void allowsMemberAndPrimesOrgContext() {
    api.ownProject(101, 7);
    api.joinOrganization(person.id(), 7);

    Reply reply = api.as(person).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(scope.get()).isEqualTo(OptionalLong.of(7));
  }

  @Test
  void unknownProjectIsAccessException404() {
    Reply reply = api.as(person).get(ROUTE);

    Replies.assertNotFound(reply, 101, ROUTE);
    verifyNoInteractions(useCase, api.mock(MembershipRepository.class));
  }

  @Test
  void nonMemberIs404NotForbidden() {
    api.ownProject(101, 7);

    Reply reply = api.as(person).get(ROUTE);

    Replies.assertNotFound(reply, 101, ROUTE);
    verifyNoInteractions(useCase);
  }

  @Test
  void orgScopeDoesNotOutliveTheRequest() {
    api.ownProject(101, 7);
    api.joinOrganization(person.id(), 7);
    AtomicReference<OptionalLong> afterwards = new AtomicReference<>();
    when(api.mock(PatUseCase.class).list(person.id()))
        .thenAnswer(
            call -> {
              afterwards.set(organizationInScope());
              return List.of();
            });

    for (int request = 0; request < 20; request++) {
      api.as(person).get(ROUTE);
      api.as(person).get("/api/v1/me/tokens");
      assertThat(afterwards.get()).isEmpty();
    }
  }

  @Test
  void orgScopeDoesNotOutliveAFailedRequest() {
    api.ownProject(101, 7);
    api.joinOrganization(person.id(), 7);
    when(useCase.list(anyLong())).thenThrow(new IllegalStateException("use case failed"));
    AtomicReference<OptionalLong> afterwards = new AtomicReference<>();
    when(api.mock(PatUseCase.class).list(person.id()))
        .thenAnswer(
            call -> {
              afterwards.set(organizationInScope());
              return List.of();
            });

    assertThat(api.as(person).get(ROUTE).status()).isEqualTo(500);
    api.as(person).get("/api/v1/me/tokens");

    assertThat(afterwards.get()).isEmpty();
  }

  @Test
  void pathWithoutARouteAnswers500WithoutALookup() {
    Reply reply = api.as(person).get(ROUTE + "/nothing/here");

    assertThat(reply.status()).isEqualTo(500);
    verifyNoInteractions(useCase, api.mock(MembershipRepository.class));
  }

  @Test
  void refusedMethodIsAnsweredByRoutingWithoutALookup() {
    Reply reply = api.as(person).send("PATCH", ROUTE, null);

    assertThat(reply.status()).isEqualTo(405);
    verifyNoInteractions(useCase, api.mock(MembershipRepository.class));
  }

  @Test
  void nonUuidJwtSubjectIsProgrammingError() {
    Map<String, Object> claims =
        api.issuer().claims(person.id(), person.email(), Instant.now().plusSeconds(600));
    claims.put("sub", "not-a-uuid");

    Reply reply = api.anonymous().bearer(api.issuer().sign(claims)).get(ROUTE);

    assertThat(reply.status()).isEqualTo(500);
    assertThat(reply.body()).doesNotContain("not-a-uuid").doesNotContain("Exception");
    verifyNoInteractions(useCase, api.mock(MembershipRepository.class));
  }

  @Test
  void noAuthenticationIsProgrammingError() {
    MembershipRepository memberships = mock(MembershipRepository.class);
    CurrentActor actor = Optional::empty;
    Router router = mock(Router.class);
    ProjectAccessFilter filter =
        new ProjectAccessFilter(mock(ProjectRepository.class), memberships, actor, router);
    HttpRequest<?> request = HttpRequest.GET(ROUTE);
    RouteMatch<?> match = mock(RouteMatch.class);
    when(match.getVariableValues()).thenReturn(Map.of("projectId", "101"));
    RouteAttributes.setRouteMatch(request, match);

    assertThatThrownBy(() -> filter.guard(request, mock(MutablePropagatedContext.class)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("No authenticated caller");
    verifyNoInteractions(memberships);
  }

  private static OptionalLong organizationInScope() {
    return api.bean(CurrentOrganization.class).id();
  }
}

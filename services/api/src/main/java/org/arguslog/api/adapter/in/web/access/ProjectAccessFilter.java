package org.arguslog.api.adapter.in.web.access;

import io.micronaut.core.order.Ordered;
import io.micronaut.core.propagation.MutablePropagatedContext;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.web.router.Router;
import java.util.OptionalLong;
import java.util.UUID;
import org.arguslog.api.application.port.MembershipRepository;
import org.arguslog.api.application.port.ProjectRepository;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.adapter.in.web.PropagatedRequestContext;
import org.arguslog.api.security.adapter.in.web.RequestFilterOrder;
import org.arguslog.api.security.adapter.in.web.RouteResolution;
import org.arguslog.api.security.application.port.CurrentActor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Guards every route below a project: resolves the project's organization, verifies that the caller
 * is a member and scopes the rest of the request to it for row-level security.
 *
 * <p>404 (not 403) is returned for non-members on purpose — Sentry-style: we never confirm that a
 * project exists to anyone outside its organization.
 */
@ServerFilter("/api/v1/projects/**")
class ProjectAccessFilter implements Ordered {

  private static final Logger log = LoggerFactory.getLogger(ProjectAccessFilter.class);

  private final ProjectRepository projects;
  private final MembershipRepository memberships;
  private final CurrentActor actor;
  private final Router router;

  ProjectAccessFilter(
      ProjectRepository projects,
      MembershipRepository memberships,
      CurrentActor actor,
      Router router) {
    this.projects = projects;
    this.memberships = memberships;
    this.actor = actor;
    this.router = router;
  }

  @RequestFilter
  @ExecuteOn(TaskExecutors.BLOCKING)
  void guard(HttpRequest<?> request, MutablePropagatedContext context) {
    switch (RouteResolution.of(router, request)) {
      case HANDLED -> context.add(PropagatedRequestContext.organization(authorize(request)));
      // The published answer for a path below a project that does not exist is a 500.
      case NO_SUCH_PATH -> throw new IllegalStateException("No route below this project");
      case REFUSED -> {}
    }
  }

  @Override
  public int getOrder() {
    return RequestFilterOrder.PROJECT_ACCESS;
  }

  private long authorize(HttpRequest<?> request) {
    long projectId = PathVariables.identifier(request, "projectId");
    UUID userId = actor.userId();
    OptionalLong orgId = projects.findOrgIdForProject(projectId);
    if (orgId.isEmpty()) {
      throw AccessException.notFound(projectId);
    }
    if (!memberships.userIsMemberOfOrg(userId, orgId.getAsLong())) {
      log.debug("user {} denied access to project {}", userId, projectId);
      throw AccessException.forbidden(projectId);
    }
    return orgId.getAsLong();
  }
}

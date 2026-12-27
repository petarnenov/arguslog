package org.arguslog.api.adapter.in.web.access;

import io.micronaut.core.order.Ordered;
import io.micronaut.core.propagation.MutablePropagatedContext;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.web.router.Router;
import java.util.UUID;
import org.arguslog.api.application.port.MembershipRepository;
import org.arguslog.api.security.AccessException;
import org.arguslog.api.security.adapter.in.web.PropagatedRequestContext;
import org.arguslog.api.security.adapter.in.web.RequestFilterOrder;
import org.arguslog.api.security.adapter.in.web.RouteResolution;
import org.arguslog.api.security.application.port.CurrentActor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Same shape as {@link ProjectAccessFilter} for routes that carry the organization directly, so
 * there is no project to resolve it from.
 */
@ServerFilter("/api/v1/orgs/*/**")
class OrgAccessFilter implements Ordered {

  private static final Logger log = LoggerFactory.getLogger(OrgAccessFilter.class);

  private final MembershipRepository memberships;
  private final CurrentActor actor;
  private final Router router;

  OrgAccessFilter(MembershipRepository memberships, CurrentActor actor, Router router) {
    this.memberships = memberships;
    this.actor = actor;
    this.router = router;
  }

  @RequestFilter
  @ExecuteOn(TaskExecutors.BLOCKING)
  void guard(HttpRequest<?> request, MutablePropagatedContext context) {
    switch (RouteResolution.of(router, request)) {
      case HANDLED -> context.add(PropagatedRequestContext.organization(authorize(request)));
      // The published answer for a path below an organization that does not exist is a 500.
      case NO_SUCH_PATH -> throw new IllegalStateException("No route below this organization");
      case REFUSED -> {}
    }
  }

  @Override
  public int getOrder() {
    return RequestFilterOrder.ORG_ACCESS;
  }

  private long authorize(HttpRequest<?> request) {
    long orgId = PathVariables.identifier(request, "orgId");
    UUID userId = actor.userId();
    if (!memberships.userIsMemberOfOrg(userId, orgId)) {
      log.debug("user {} denied access to org {}", userId, orgId);
      // 404 (not 403) — never confirm an org's existence to non-members.
      throw AccessException.notFound(orgId);
    }
    return orgId;
  }
}

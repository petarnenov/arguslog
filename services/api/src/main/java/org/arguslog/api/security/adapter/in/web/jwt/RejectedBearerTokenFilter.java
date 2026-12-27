package org.arguslog.api.security.adapter.in.web.jwt;

import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import org.arguslog.api.security.adapter.in.web.RequestFilterOrder;
import org.jspecify.annotations.Nullable;

/** A JWT that does not authenticate is refused on public paths too. */
@ServerFilter(ServerFilter.MATCH_ALL_PATTERN)
class RejectedBearerTokenFilter implements Ordered {

  private final BearerChallenge challenge;

  RejectedBearerTokenFilter(BearerChallenge challenge) {
    this.challenge = challenge;
  }

  @RequestFilter
  @Nullable HttpResponse<?> refuse(HttpRequest<?> request) {
    boolean rejected =
        request.getUserPrincipal().isEmpty() && challenge.presentsRejectableToken(request);
    return rejected ? challenge.unauthorized(request) : null;
  }

  @Override
  public int getOrder() {
    return RequestFilterOrder.REJECTED_BEARER;
  }
}

package org.arguslog.api.security.adapter.in.web;

import io.micronaut.http.filter.ServerFilterPhase;

/** The order of the request filters that run after authentication. */
public final class RequestFilterOrder {

  public static final int REJECTED_BEARER = ServerFilterPhase.SECURITY.order() + 50;
  public static final int REQUIRED_CONTENT_TYPE = ServerFilterPhase.SECURITY.order() + 75;
  public static final int USER_SYNC = ServerFilterPhase.SECURITY.order() + 100;
  public static final int PROJECT_ACCESS = ServerFilterPhase.SECURITY.order() + 200;
  public static final int ORG_ACCESS = ServerFilterPhase.SECURITY.order() + 300;
  public static final int RATE_LIMIT = ServerFilterPhase.SECURITY.order() + 400;
  public static final int TRAILING_SLASH = ServerFilterPhase.SECURITY.order() + 500;

  private RequestFilterOrder() {}
}

package org.arguslog.api.security.adapter.in.web;

import io.micronaut.security.authentication.Authentication;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.arguslog.api.security.domain.PatScope;

/** The authentication of a request made with a personal access token. */
public final class AccessTokenAuthentication implements Authentication {

  /** What tells a personal access token apart from a JWT in a bearer header. */
  public static final String TOKEN_PREFIX = "arglog_pat_";

  private static final long serialVersionUID = 1L;

  private final UUID userId;
  private final transient Set<PatScope> scopes;

  public AccessTokenAuthentication(UUID userId, Set<PatScope> scopes) {
    this.userId = userId;
    this.scopes = Set.copyOf(scopes);
  }

  @Override
  public String getName() {
    return userId.toString();
  }

  @Override
  public Map<String, Object> getAttributes() {
    return Map.of();
  }

  UUID userId() {
    return userId;
  }

  Set<PatScope> scopes() {
    return scopes;
  }
}

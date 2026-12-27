package org.arguslog.api.auth;

/**
 * A personal access token tried an operation that its scopes do not allow, or that no token may
 * perform.
 */
public final class MissingPatScopeException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  MissingPatScopeException(String message) {
    super(message);
  }
}

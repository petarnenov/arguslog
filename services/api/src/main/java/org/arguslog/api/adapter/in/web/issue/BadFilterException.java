package org.arguslog.api.adapter.in.web.issue;

/** A query or body filter value the issue routes cannot interpret. */
public final class BadFilterException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public BadFilterException(String field, String value, String hint) {
    super("query parameter '" + field + "'='" + value + "' is invalid: " + hint);
  }
}

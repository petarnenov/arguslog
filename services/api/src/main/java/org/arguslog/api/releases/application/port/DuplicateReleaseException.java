package org.arguslog.api.releases.application.port;

/** The project already holds a release with the requested version. */
public final class DuplicateReleaseException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public DuplicateReleaseException(Throwable cause) {
    super(cause);
  }
}

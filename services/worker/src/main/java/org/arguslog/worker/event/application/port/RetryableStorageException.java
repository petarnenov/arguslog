package org.arguslog.worker.event.application.port;

/** The event could not be stored now; a later attempt may succeed. */
public class RetryableStorageException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public RetryableStorageException(String message, Throwable cause) {
    super(message, cause);
  }
}

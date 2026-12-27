package org.arguslog.worker.event.application.port;

/** The store can never accept this event, however often it is offered. */
public class EventRejectedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public EventRejectedException(String message, Throwable cause) {
    super(message, cause);
  }
}

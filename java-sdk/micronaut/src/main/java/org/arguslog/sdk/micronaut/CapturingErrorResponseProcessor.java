package org.arguslog.sdk.micronaut;

import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.server.exceptions.response.ErrorContext;
import io.micronaut.http.server.exceptions.response.ErrorResponseProcessor;
import io.micronaut.web.router.RouteAttributes;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.Level;

/**
 * Captures the failure of a request that no exception handler took.
 *
 * <p>Exception handlers use the same processor. Micronaut stores the exception on the response
 * before it calls the processor only when it creates the default error response; for a handled
 * exception it does so after the handler returned.
 */
final class CapturingErrorResponseProcessor<T> implements ErrorResponseProcessor<T> {

  private final ErrorResponseProcessor<T> delegate;

  CapturingErrorResponseProcessor(ErrorResponseProcessor<T> delegate) {
    this.delegate = delegate;
  }

  @Override
  public MutableHttpResponse<T> processResponse(
      ErrorContext errorContext, MutableHttpResponse<?> baseResponse) {
    RouteAttributes.getException(baseResponse)
        .ifPresent(
            unhandled ->
                Arguslog.captureUnhandled(
                    unhandled,
                    CaptureTags.of("http-server")
                        .withRequest(errorContext.getRequest())
                        .at(Level.ERROR)));
    return delegate.processResponse(errorContext, baseResponse);
  }
}

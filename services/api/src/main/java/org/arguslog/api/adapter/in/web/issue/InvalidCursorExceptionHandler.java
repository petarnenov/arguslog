package org.arguslog.api.adapter.in.web.issue;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.CursorCodec.InvalidCursorException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class InvalidCursorExceptionHandler
    implements ExceptionHandler<InvalidCursorException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidCursorException e) {
    return ProblemResponses.problem(
        request, HttpStatus.BAD_REQUEST, "invalid-cursor", "Invalid cursor", e.getMessage());
  }
}

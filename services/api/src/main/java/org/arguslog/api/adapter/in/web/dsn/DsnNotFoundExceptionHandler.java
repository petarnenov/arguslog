package org.arguslog.api.adapter.in.web.dsn;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.DsnUseCase.DsnNotFoundException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class DsnNotFoundExceptionHandler
    implements ExceptionHandler<DsnNotFoundException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, DsnNotFoundException e) {
    return ProblemResponses.problem(
        request, HttpStatus.NOT_FOUND, "dsn-not-found", "DSN not found", e.getMessage());
  }
}

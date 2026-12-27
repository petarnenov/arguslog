package org.arguslog.api.adapter.in.web.dsn;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.DsnUseCase.DsnAlreadyRevokedException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class DsnAlreadyRevokedExceptionHandler
    implements ExceptionHandler<DsnAlreadyRevokedException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, DsnAlreadyRevokedException e) {
    return ProblemResponses.problem(
        request, HttpStatus.CONFLICT, "dsn-already-revoked", "DSN already revoked", e.getMessage());
  }
}

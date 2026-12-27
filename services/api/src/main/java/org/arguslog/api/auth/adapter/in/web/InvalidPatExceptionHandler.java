package org.arguslog.api.auth.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.auth.application.PatUseCase.InvalidPatException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class InvalidPatExceptionHandler implements ExceptionHandler<InvalidPatException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidPatException e) {
    return ProblemResponses.problem(
        request, HttpStatus.BAD_REQUEST, "invalid-pat", "Invalid token", e.getMessage());
  }
}

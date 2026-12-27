package org.arguslog.api.adapter.in.web.org;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.OrgUseCase.InvalidOrgException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class InvalidOrgExceptionHandler implements ExceptionHandler<InvalidOrgException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidOrgException e) {
    return ProblemResponses.problem(
        request, HttpStatus.BAD_REQUEST, "invalid-org", "Invalid org", e.getMessage());
  }
}

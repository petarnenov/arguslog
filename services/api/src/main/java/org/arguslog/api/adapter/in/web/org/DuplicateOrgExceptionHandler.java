package org.arguslog.api.adapter.in.web.org;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.OrgUseCase.DuplicateOrgException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class DuplicateOrgExceptionHandler
    implements ExceptionHandler<DuplicateOrgException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, DuplicateOrgException e) {
    return ProblemResponses.problem(
        request, HttpStatus.CONFLICT, "duplicate-org", "Duplicate org", e.getMessage());
  }
}

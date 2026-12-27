package org.arguslog.api.adapter.in.web.project;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.ProjectUseCase.DuplicateProjectException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class DuplicateProjectExceptionHandler
    implements ExceptionHandler<DuplicateProjectException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, DuplicateProjectException e) {
    return ProblemResponses.problem(
        request, HttpStatus.CONFLICT, "duplicate-project", "Duplicate project", e.getMessage());
  }
}

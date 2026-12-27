package org.arguslog.api.adapter.in.web.project;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.ProjectUseCase.ProjectAccessDeniedException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class ProjectAccessDeniedExceptionHandler
    implements ExceptionHandler<ProjectAccessDeniedException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, ProjectAccessDeniedException e) {
    return ProblemResponses.problem(
        request, HttpStatus.FORBIDDEN, "project-access-denied", "Forbidden", e.getMessage());
  }
}

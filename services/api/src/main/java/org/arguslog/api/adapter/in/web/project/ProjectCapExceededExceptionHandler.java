package org.arguslog.api.adapter.in.web.project;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.ProjectCapExceededException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class ProjectCapExceededExceptionHandler
    implements ExceptionHandler<ProjectCapExceededException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, ProjectCapExceededException e) {
    return ProblemResponses.problem(
        request,
        HttpStatus.PAYMENT_REQUIRED,
        "project-cap-exceeded",
        "Project cap exceeded",
        e.getMessage());
  }
}

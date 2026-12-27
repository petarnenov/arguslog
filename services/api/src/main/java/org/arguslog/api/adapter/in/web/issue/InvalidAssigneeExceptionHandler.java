package org.arguslog.api.adapter.in.web.issue;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.IssueTriageUseCase.InvalidAssigneeException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class InvalidAssigneeExceptionHandler
    implements ExceptionHandler<InvalidAssigneeException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidAssigneeException e) {
    return ProblemResponses.problem(
        request, HttpStatus.BAD_REQUEST, "invalid-assignee", "Invalid assignee", e.getMessage());
  }
}

package org.arguslog.api.adapter.in.web.org;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.OrgUseCase.OrgAccessDeniedException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class OrgAccessDeniedExceptionHandler
    implements ExceptionHandler<OrgAccessDeniedException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, OrgAccessDeniedException e) {
    return ProblemResponses.problem(
        request, HttpStatus.FORBIDDEN, "org-access-denied", "Forbidden", e.getMessage());
  }
}

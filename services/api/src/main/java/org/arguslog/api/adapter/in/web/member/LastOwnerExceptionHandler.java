package org.arguslog.api.adapter.in.web.member;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.MemberUseCase.LastOwnerException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class LastOwnerExceptionHandler implements ExceptionHandler<LastOwnerException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, LastOwnerException e) {
    return ProblemResponses.problem(
        request, HttpStatus.CONFLICT, "last-owner", "Last owner", e.getMessage());
  }
}

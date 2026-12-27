package org.arguslog.api.adapter.in.web.member;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.MemberUseCase.MemberAccessDeniedException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class MemberAccessDeniedExceptionHandler
    implements ExceptionHandler<MemberAccessDeniedException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, MemberAccessDeniedException e) {
    return ProblemResponses.problem(
        request, HttpStatus.FORBIDDEN, "member-access-denied", "Forbidden", e.getMessage());
  }
}

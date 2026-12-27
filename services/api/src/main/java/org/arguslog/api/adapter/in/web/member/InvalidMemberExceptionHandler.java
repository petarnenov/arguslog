package org.arguslog.api.adapter.in.web.member;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.MemberUseCase.InvalidMemberException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class InvalidMemberExceptionHandler
    implements ExceptionHandler<InvalidMemberException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidMemberException e) {
    return ProblemResponses.problem(
        request, HttpStatus.BAD_REQUEST, "invalid-member", "Invalid member", e.getMessage());
  }
}

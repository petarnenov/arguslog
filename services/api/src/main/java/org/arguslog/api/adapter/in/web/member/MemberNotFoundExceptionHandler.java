package org.arguslog.api.adapter.in.web.member;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.MemberUseCase.MemberNotFoundException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class MemberNotFoundExceptionHandler
    implements ExceptionHandler<MemberNotFoundException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, MemberNotFoundException e) {
    return ProblemResponses.problem(
        request, HttpStatus.NOT_FOUND, "member-not-found", "Member not found", e.getMessage());
  }
}

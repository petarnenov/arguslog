package org.arguslog.api.adapter.in.web.member;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.MemberCapExceededException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class MemberCapExceededExceptionHandler
    implements ExceptionHandler<MemberCapExceededException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, MemberCapExceededException e) {
    return ProblemResponses.problem(
        request,
        HttpStatus.PAYMENT_REQUIRED,
        "member-cap-exceeded",
        "Member cap exceeded",
        e.getMessage());
  }
}

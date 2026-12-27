package org.arguslog.api.adapter.in.web.issue;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class BadFilterExceptionHandler implements ExceptionHandler<BadFilterException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, BadFilterException e) {
    return ProblemResponses.problem(
        request, HttpStatus.BAD_REQUEST, "invalid-filter", "Invalid filter", e.getMessage());
  }
}

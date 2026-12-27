package org.arguslog.api.releases.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.problem.ProblemResponses;
import org.arguslog.api.releases.application.ReleaseUseCase.InvalidReleaseException;

@Singleton
class InvalidReleaseExceptionHandler
    implements ExceptionHandler<InvalidReleaseException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidReleaseException e) {
    return ProblemResponses.problem(
        request, HttpStatus.BAD_REQUEST, "invalid-release", "Invalid release", e.getMessage());
  }
}

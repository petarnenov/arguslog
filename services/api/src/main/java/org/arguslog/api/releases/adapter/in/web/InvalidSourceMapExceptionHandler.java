package org.arguslog.api.releases.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.problem.ProblemResponses;
import org.arguslog.api.releases.application.SourceMapArtifactUseCase.InvalidSourceMapException;

@Singleton
class InvalidSourceMapExceptionHandler
    implements ExceptionHandler<InvalidSourceMapException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidSourceMapException e) {
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_REQUEST,
        "invalid-sourcemap",
        "Invalid sourcemap upload",
        e.getMessage());
  }
}

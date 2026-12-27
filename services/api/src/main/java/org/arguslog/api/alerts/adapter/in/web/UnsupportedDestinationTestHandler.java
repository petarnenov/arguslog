package org.arguslog.api.alerts.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import java.util.Map;
import org.arguslog.api.alerts.application.AlertDestinationTester.UnsupportedKindException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class UnsupportedDestinationTestHandler
    implements ExceptionHandler<UnsupportedKindException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, UnsupportedKindException e) {
    // This problem has never had a type of its own.
    return ProblemResponses.problem(
        request,
        HttpStatus.UNPROCESSABLE_ENTITY,
        "",
        "Test not supported for this destination kind",
        e.getMessage(),
        Map.of("type", "about:blank"));
  }
}

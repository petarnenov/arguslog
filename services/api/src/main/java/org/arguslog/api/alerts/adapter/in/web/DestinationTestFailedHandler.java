package org.arguslog.api.alerts.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import java.util.Map;
import org.arguslog.api.alerts.application.AlertDestinationTester.TestFailedException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class DestinationTestFailedHandler
    implements ExceptionHandler<TestFailedException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, TestFailedException e) {
    // This problem has never had a type of its own.
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_GATEWAY,
        "",
        "Test message failed",
        e.getMessage(),
        Map.of("type", "about:blank"));
  }
}

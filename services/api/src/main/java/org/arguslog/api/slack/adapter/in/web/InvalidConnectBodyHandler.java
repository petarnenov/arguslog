package org.arguslog.api.slack.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import java.util.Map;
import org.arguslog.api.problem.ProblemResponses;
import org.arguslog.api.slack.adapter.in.web.IntegrationsSlackController.InvalidConnectBodyException;

@Singleton
class InvalidConnectBodyHandler
    implements ExceptionHandler<InvalidConnectBodyException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidConnectBodyException e) {
    // This problem has never had a type of its own.
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_REQUEST,
        "",
        "Invalid Slack workspace connect request",
        e.getMessage(),
        Map.of("type", "about:blank"));
  }
}

package org.arguslog.api.slack.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import java.util.Map;
import org.arguslog.api.problem.ProblemResponses;
import org.arguslog.api.slack.adapter.in.web.IntegrationsSlackController.SlackTestFailedException;

@Singleton
class SlackTestFailedHandler
    implements ExceptionHandler<SlackTestFailedException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, SlackTestFailedException e) {
    // This problem has never had a type of its own.
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_GATEWAY,
        "",
        "Slack test message failed",
        e.getMessage(),
        Map.of("type", "about:blank"));
  }
}

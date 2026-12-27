package org.arguslog.api.slack.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import java.util.Map;
import org.arguslog.api.problem.ProblemResponses;
import org.arguslog.api.slack.adapter.in.web.IntegrationsSlackController.MissingWebhookException;

@Singleton
class MissingWebhookHandler implements ExceptionHandler<MissingWebhookException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, MissingWebhookException e) {
    // This problem has never had a type of its own.
    return ProblemResponses.problem(
        request,
        HttpStatus.UNPROCESSABLE_ENTITY,
        "",
        "Slack workspace has no incoming webhook",
        e.getMessage(),
        Map.of("type", "about:blank"));
  }
}

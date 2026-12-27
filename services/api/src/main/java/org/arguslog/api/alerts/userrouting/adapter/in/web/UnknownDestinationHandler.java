package org.arguslog.api.alerts.userrouting.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.alerts.userrouting.application.UserAlertRoutingService.UnknownDestinationException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class UnknownDestinationHandler
    implements ExceptionHandler<UnknownDestinationException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, UnknownDestinationException e) {
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_REQUEST,
        "unknown-alert-destination",
        "Unknown alert destination",
        e.getMessage());
  }
}

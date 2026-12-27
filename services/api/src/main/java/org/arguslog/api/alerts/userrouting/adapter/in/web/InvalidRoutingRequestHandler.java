package org.arguslog.api.alerts.userrouting.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.alerts.userrouting.adapter.in.web.UserAlertRoutingController.InvalidRoutingRequestException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class InvalidRoutingRequestHandler
    implements ExceptionHandler<InvalidRoutingRequestException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidRoutingRequestException e) {
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_REQUEST,
        "invalid-routing-request",
        "Invalid routing request",
        e.getMessage());
  }
}

package org.arguslog.api.alerts.userrouting.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.alerts.userrouting.application.port.UserAlertRoutingRepository.DuplicateRowException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class DuplicateRoutingHandler implements ExceptionHandler<DuplicateRowException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, DuplicateRowException e) {
    return ProblemResponses.problem(
        request,
        HttpStatus.CONFLICT,
        "duplicate-alert-routing",
        "Duplicate alert routing override",
        e.getMessage());
  }
}

package org.arguslog.api.alerts.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.alerts.application.AlertRuleUseCase.InvalidAlertRuleException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class InvalidAlertRuleHandler
    implements ExceptionHandler<InvalidAlertRuleException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, InvalidAlertRuleException e) {
    return ProblemResponses.problem(
        request,
        HttpStatus.BAD_REQUEST,
        "invalid-alert-rule",
        "Invalid alert rule",
        e.getMessage());
  }
}

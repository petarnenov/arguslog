package org.arguslog.api.adapter.in.web.org;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.application.OrgUseCase.OrgQuotaExceededException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class OrgQuotaExceededExceptionHandler
    implements ExceptionHandler<OrgQuotaExceededException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, OrgQuotaExceededException e) {
    return ProblemResponses.problem(
        request,
        HttpStatus.PAYMENT_REQUIRED,
        "org-cap-exceeded",
        "Org cap exceeded",
        e.getMessage());
  }
}

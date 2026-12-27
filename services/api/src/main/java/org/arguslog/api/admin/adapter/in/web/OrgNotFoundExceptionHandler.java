package org.arguslog.api.admin.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.admin.adapter.in.web.AdminController.OrgNotFoundException;
import org.arguslog.api.problem.ProblemResponses;

@Singleton
class OrgNotFoundExceptionHandler
    implements ExceptionHandler<OrgNotFoundException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, OrgNotFoundException e) {
    return ProblemResponses.problem(
        request, HttpStatus.NOT_FOUND, "org-not-found", "Org not found", e.getMessage());
  }
}

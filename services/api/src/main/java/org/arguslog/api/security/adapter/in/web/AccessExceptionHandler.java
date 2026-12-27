package org.arguslog.api.security.adapter.in.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.problem.ProblemResponses;
import org.arguslog.api.security.AccessException;

@Singleton
public class AccessExceptionHandler implements ExceptionHandler<AccessException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, AccessException e) {
    boolean notFound = e.status() == HttpStatus.NOT_FOUND.getCode();
    return ProblemResponses.problem(
        request,
        HttpStatus.valueOf(e.status()),
        notFound ? "not-found" : "forbidden",
        notFound ? "Not found" : "Forbidden",
        e.getMessage());
  }
}

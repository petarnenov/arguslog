package org.arguslog.api.auth.adapter.in.web;

import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;
import org.arguslog.api.auth.MissingPatScopeException;

@Singleton
class MissingPatScopeExceptionHandler
    implements ExceptionHandler<MissingPatScopeException, HttpResponse<?>> {

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public HttpResponse<?> handle(HttpRequest request, MissingPatScopeException e) {
    return HttpResponse.status(HttpStatus.FORBIDDEN).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
  }
}

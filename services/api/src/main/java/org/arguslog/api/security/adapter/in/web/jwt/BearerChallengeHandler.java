package org.arguslog.api.security.adapter.in.web.jwt;

import io.micronaut.context.annotation.Replaces;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import io.micronaut.security.authentication.AuthorizationException;
import io.micronaut.security.authentication.DefaultAuthorizationExceptionHandler;
import jakarta.inject.Singleton;

@Singleton
@Replaces(DefaultAuthorizationExceptionHandler.class)
class BearerChallengeHandler
    implements ExceptionHandler<AuthorizationException, MutableHttpResponse<?>> {

  private final BearerChallenge challenge;

  BearerChallengeHandler(BearerChallenge challenge) {
    this.challenge = challenge;
  }

  @Override
  @SuppressWarnings("rawtypes") // the interface declares a raw request
  public MutableHttpResponse<?> handle(HttpRequest request, AuthorizationException e) {
    if (e.isForbidden()) {
      return HttpResponse.status(HttpStatus.FORBIDDEN)
          .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
    }
    return challenge.unauthorized(request);
  }
}

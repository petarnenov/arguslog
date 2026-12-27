package org.arguslog.api.security.adapter.in.web.jwt;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpResponse;
import jakarta.inject.Singleton;
import java.text.ParseException;
import java.util.Optional;

/** The empty 401 answer and its WWW-Authenticate header. All texts are fixed. */
@Singleton
class BearerChallenge {

  private static final String BEARER = "Bearer";
  private static final String INVALID_TOKEN =
      "Bearer error=\"invalid_token\", error_description=\"An error occurred while attempting to"
          + " decode the Jwt: %s\", error_uri=\"https://tools.ietf.org/html/rfc6750#section-3.1\"";

  private final JwtBearerTokenReader tokens;
  private final IssuerAndLifetimeClaimsValidator<HttpRequest<?>> claimsValidator;
  private final IssuerKeySetClient keySets;

  BearerChallenge(
      JwtBearerTokenReader tokens,
      IssuerAndLifetimeClaimsValidator<HttpRequest<?>> claimsValidator,
      IssuerKeySetClient keySets) {
    this.tokens = tokens;
    this.claimsValidator = claimsValidator;
    this.keySets = keySets;
  }

  boolean presentsRejectableToken(HttpRequest<?> request) {
    return tokens.findToken(request).isPresent();
  }

  MutableHttpResponse<?> unauthorized(HttpRequest<?> request) {
    String challenge = tokens.findToken(request).flatMap(this::invalidToken).orElse(BEARER);
    return HttpResponse.status(HttpStatus.UNAUTHORIZED)
        .header(HttpHeaders.WWW_AUTHENTICATE, challenge);
  }

  private Optional<String> invalidToken(String token) {
    return reason(token).map(INVALID_TOKEN::formatted);
  }

  /** Why a token that did not authenticate was refused; empty when it could not be checked. */
  private Optional<String> reason(String token) {
    try {
      JWTClaimsSet claims = JWTParser.parse(token).getJWTClaimsSet();
      return claimsValidator.refusal(claims).or(this::signatureRefusal);
    } catch (ParseException e) {
      return Optional.of("Malformed token");
    }
  }

  private Optional<String> signatureRefusal() {
    return keySets.lastLoadFailed()
        ? Optional.empty()
        : Optional.of("Signed JWT rejected: Invalid signature");
  }
}

package org.arguslog.api.security.adapter.in.web.jwt;

import com.nimbusds.jwt.JWTClaimsSet;
import io.micronaut.context.annotation.Property;
import io.micronaut.security.token.Claims;
import io.micronaut.security.token.jwt.validator.GenericJwtClaimsValidator;
import io.micronaut.security.token.jwt.validator.JWTClaimsSetUtils;
import jakarta.inject.Singleton;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The issuer must equal the configured one exactly; the built-in issuer check only compares a
 * suffix, so it is not used.
 */
@Singleton
class IssuerAndLifetimeClaimsValidator<T> implements GenericJwtClaimsValidator<T> {

  private static final Duration CLOCK_SKEW = Duration.ofSeconds(60);

  private final String issuer;
  private final Clock clock;

  IssuerAndLifetimeClaimsValidator(@Property(name = "keycloak.issuer") String issuer, Clock clock) {
    this.issuer = issuer;
    this.clock = clock;
  }

  @Override
  public boolean validate(Claims claims, @Nullable T request) {
    return refusal(JWTClaimsSetUtils.jwtClaimsSetFromClaims(claims)).isEmpty();
  }

  /** Why these claims are refused, as the text of the bearer challenge. */
  Optional<String> refusal(JWTClaimsSet claims) {
    Instant now = clock.instant();
    Date expiresAt = claims.getExpirationTime();
    if (expiresAt != null && expiresAt.toInstant().plus(CLOCK_SKEW).isBefore(now)) {
      return Optional.of("Jwt expired at " + expiresAt.toInstant());
    }
    Date notBefore = claims.getNotBeforeTime();
    if (notBefore != null && notBefore.toInstant().minus(CLOCK_SKEW).isAfter(now)) {
      return Optional.of("Jwt used before " + notBefore.toInstant());
    }
    return issuer.equals(claims.getIssuer())
        ? Optional.empty()
        : Optional.of("The iss claim is not valid");
  }
}

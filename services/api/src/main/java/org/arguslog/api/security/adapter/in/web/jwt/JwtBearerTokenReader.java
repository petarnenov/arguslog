package org.arguslog.api.security.adapter.in.web.jwt;

import io.micronaut.context.annotation.Replaces;
import io.micronaut.security.token.bearer.BearerTokenConfiguration;
import io.micronaut.security.token.bearer.BearerTokenReader;
import jakarta.inject.Singleton;
import java.util.Optional;
import org.arguslog.api.security.adapter.in.web.AccessTokenAuthentication;

/** Keeps personal access tokens away from the JWT validators. */
@Singleton
@Replaces(BearerTokenReader.class)
class JwtBearerTokenReader extends BearerTokenReader {

  JwtBearerTokenReader(BearerTokenConfiguration configuration) {
    super(configuration);
  }

  @Override
  protected Optional<String> extractTokenFromAuthorization(String authorization) {
    return super.extractTokenFromAuthorization(authorization)
        .filter(token -> !token.startsWith(AccessTokenAuthentication.TOKEN_PREFIX));
  }
}

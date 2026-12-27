package org.arguslog.api.security.adapter.in.web.cors;

import io.micronaut.http.server.HttpServerConfiguration.CorsConfiguration;
import jakarta.inject.Singleton;

/** The browser origins the server's CORS configuration admits. */
@Singleton
class ConfiguredOrigins {

  private final CorsConfiguration cors;

  ConfiguredOrigins(CorsConfiguration cors) {
    this.cors = cors;
  }

  boolean contains(String origin) {
    return cors.getConfigurations().values().stream()
        .anyMatch(configuration -> configuration.getAllowedOrigins().contains(origin));
  }
}

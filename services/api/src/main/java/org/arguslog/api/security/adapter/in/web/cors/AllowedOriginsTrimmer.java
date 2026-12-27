package org.arguslog.api.security.adapter.in.web.cors;

import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.http.server.HttpServerConfiguration.CorsConfiguration;
import jakarta.inject.Singleton;

/** CORS_ORIGINS may have spaces after its commas, which the list conversion keeps. */
@Singleton
class AllowedOriginsTrimmer implements BeanCreatedEventListener<CorsConfiguration> {

  @Override
  public CorsConfiguration onCreated(BeanCreatedEvent<CorsConfiguration> event) {
    CorsConfiguration cors = event.getBean();
    cors.getConfigurations()
        .values()
        .forEach(
            origins ->
                origins.setAllowedOrigins(
                    origins.getAllowedOrigins().stream().map(String::strip).toList()));
    return cors;
  }
}

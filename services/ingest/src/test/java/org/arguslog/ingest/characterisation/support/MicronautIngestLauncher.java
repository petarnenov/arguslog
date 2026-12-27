package org.arguslog.ingest.characterisation.support;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.env.EnvironmentPropertySource;
import io.micronaut.context.env.MapPropertySource;
import io.micronaut.runtime.server.EmbeddedServer;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;

/** Micronaut implementation; the single class to replace when the framework changes. */
public final class MicronautIngestLauncher implements ServiceLauncher {

  private EmbeddedServer server;

  @Override
  public URI start(Map<String, String> settings) {
    server = ApplicationContext.run(EmbeddedServer.class, environmentVariables(settings));
    return URI.create("http://localhost:" + server.getPort());
  }

  @Override
  public void close() {
    if (server != null) {
      server.close();
    }
  }

  /** Settings arrive as environment variables, so each framework applies its own name binding. */
  public static MapPropertySource environmentVariables(Map<String, String> settings) {
    return new MapPropertySource("test-environment", new HashMap<String, Object>(settings)) {
      @Override
      public PropertyConvention getConvention() {
        return PropertyConvention.ENVIRONMENT_VARIABLE;
      }

      @Override
      public int getOrder() {
        return EnvironmentPropertySource.POSITION + 1;
      }
    };
  }
}

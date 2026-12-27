package org.arguslog.worker.support;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.ApplicationContextBuilder;
import io.micronaut.context.env.EnvironmentPropertySource;
import io.micronaut.context.env.MapPropertySource;
import io.micronaut.runtime.server.EmbeddedServer;
import java.io.IOException;
import java.net.URL;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Real worker application contexts. Ingest is on the test classpath only to produce stream entries,
 * so its beans and configuration are hidden from the context, as they are absent in production.
 */
public final class WorkerContexts {

  private static final String INGEST_LOCATION = "/services/ingest/";

  private WorkerContexts() {}

  /** Settings arrive as environment variables. */
  public static ApplicationContextBuilder builder(Map<String, String> settings) {
    Map<String, Object> variables = new HashMap<>(settings);
    ClassLoader workerOnly = new WithoutIngest(WorkerContexts.class.getClassLoader());
    return ApplicationContext.builder()
        .classLoader(workerOnly)
        .propertySources(environmentVariables(variables));
  }

  /** Starts the application the way its main class does; the HTTP server takes a free port. */
  public static EmbeddedServer serve(Map<String, String> settings) {
    Map<String, String> variables = new HashMap<>(settings);
    variables.putIfAbsent("PORT", "-1");
    ApplicationContext context = builder(variables).start();
    return context.getBean(EmbeddedServer.class).start();
  }

  private static MapPropertySource environmentVariables(Map<String, Object> variables) {
    return new MapPropertySource("test-environment", variables) {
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

  private static final class WithoutIngest extends ClassLoader {

    private WithoutIngest(ClassLoader parent) {
      super(parent);
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
      return Collections.enumeration(visible(super.getResources(name)));
    }

    @Override
    public URL getResource(String name) {
      try {
        return visible(super.getResources(name)).stream().findFirst().orElse(null);
      } catch (IOException e) {
        return null;
      }
    }

    private static List<URL> visible(Enumeration<URL> resources) {
      return Collections.list(resources).stream()
          .filter(url -> !url.toString().contains(INGEST_LOCATION))
          .toList();
    }
  }
}

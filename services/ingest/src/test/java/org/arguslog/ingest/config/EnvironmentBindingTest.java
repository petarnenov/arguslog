package org.arguslog.ingest.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.configuration.jdbc.hikari.DatasourceConfiguration;
import io.micronaut.configuration.lettuce.DefaultRedisConfiguration;
import io.micronaut.context.ApplicationContext;
import io.micronaut.http.server.HttpServerConfiguration;
import java.net.URL;
import java.util.Map;
import org.arguslog.ingest.adapter.out.quota.AllowAllQuotaEnforcer;
import org.arguslog.ingest.adapter.out.quota.RealQuotaEnforcer;
import org.arguslog.ingest.application.port.QuotaEnforcer;
import org.arguslog.ingest.characterisation.support.MicronautIngestLauncher;
import org.arguslog.sdk.Arguslog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class EnvironmentBindingTest {

  @AfterEach
  void resetSdk() {
    Arguslog.close();
  }

  @Test
  void everyVariableFallsBackToItsDefault() {
    try (ApplicationContext context = contextWith(Map.of())) {
      DatasourceConfiguration database = context.getBean(DatasourceConfiguration.class);
      assertThat(database.getJdbcUrl()).isEqualTo("jdbc:postgresql://localhost:5432/arguslog");
      assertThat(database.getUsername()).isEqualTo("arguslog");
      assertThat(database.getPassword()).isEqualTo("arguslog");
      assertThat(database.getMaximumPoolSize()).isEqualTo(8);
      assertThat(database.getMinimumIdle()).isEqualTo(2);
      assertThat(database.getConnectionTimeout()).isEqualTo(5000);
      assertThat(database.getPoolName()).isEqualTo("arguslog-ingest-pool");
      assertThat(context.getBean(HttpServerConfiguration.class).getPort()).contains(8080);
      assertThat(context.getBean(DefaultRedisConfiguration.class).getUri())
          .hasValueSatisfying(
              uri -> {
                assertThat(uri.getHost()).isEqualTo("localhost");
                assertThat(uri.getPort()).isEqualTo(6379);
              });
      assertThat(context.getProperty("arguslog.dsn", String.class)).isEmpty();
      assertThat(context.getProperty("arguslog.environment", String.class)).contains("dev");
      assertThat(context.getProperty("arguslog.release", String.class)).contains("0.0.1-SNAPSHOT");
      assertThat(context.getBean(QuotaEnforcer.class)).isInstanceOf(RealQuotaEnforcer.class);
    }
  }

  @Test
  void everyVariableOverridesItsDefault() {
    Map<String, String> variables =
        Map.of(
            "PORT", "9123",
            "DATABASE_URL", "jdbc:postgresql://db.example.test:6000/other",
            "DATABASE_USER", "someone",
            "DATABASE_PASSWORD", "not-a-real-password",
            "REDIS_URL", "redis://cache.example.test:6500",
            "ARGUSLOG_DSN", "arguslog://key@localhost:1/api/1",
            "ARGUSLOG_ENVIRONMENT", "qa",
            "ARGUSLOG_RELEASE", "9.9.9",
            "ARGUSLOG_INGEST_QUOTA_BYPASS", "true");
    try (ApplicationContext context = contextWith(variables)) {
      DatasourceConfiguration database = context.getBean(DatasourceConfiguration.class);
      assertThat(database.getJdbcUrl()).isEqualTo(variables.get("DATABASE_URL"));
      assertThat(database.getUsername()).isEqualTo("someone");
      assertThat(database.getPassword()).isEqualTo("not-a-real-password");
      assertThat(context.getBean(HttpServerConfiguration.class).getPort()).contains(9123);
      assertThat(context.getBean(DefaultRedisConfiguration.class).getUri())
          .hasValueSatisfying(
              uri -> {
                assertThat(uri.getHost()).isEqualTo("cache.example.test");
                assertThat(uri.getPort()).isEqualTo(6500);
              });
      assertThat(context.getProperty("arguslog.dsn", String.class))
          .contains(variables.get("ARGUSLOG_DSN"));
      assertThat(context.getProperty("arguslog.environment", String.class)).contains("qa");
      assertThat(context.getProperty("arguslog.release", String.class)).contains("9.9.9");
      assertThat(context.getBean(QuotaEnforcer.class)).isInstanceOf(AllowAllQuotaEnforcer.class);
    }
  }

  @Test
  void reportingLevelDefaultsToError() throws ReflectiveOperationException {
    assertThat(reportedLevelWith(null)).isEqualTo("ERROR");
  }

  @Test
  void logLevelVariableSetsWhatIsReported() throws ReflectiveOperationException {
    assertThat(reportedLevelWith("WARN")).isEqualTo("WARN");
  }

  /**
   * Loads the shipped logback.xml into a fresh logger context. Logback is a runtime-only dependency
   * of the service, hence reflection. A system property stands in for the environment variable:
   * Logback resolves both.
   */
  private Object reportedLevelWith(String level) throws ReflectiveOperationException {
    String previous = System.getProperty("ARGUSLOG_LOG_LEVEL");
    Class<?> contextType = Class.forName("ch.qos.logback.classic.LoggerContext");
    Object logging = contextType.getConstructor().newInstance();
    try {
      if (level != null) {
        System.setProperty("ARGUSLOG_LOG_LEVEL", level);
      }
      Class<?> configuratorType = Class.forName("ch.qos.logback.classic.joran.JoranConfigurator");
      Object configurator = configuratorType.getConstructor().newInstance();
      configuratorType
          .getMethod("setContext", Class.forName("ch.qos.logback.core.Context"))
          .invoke(configurator, logging);
      configuratorType
          .getMethod("doConfigure", URL.class)
          .invoke(configurator, getClass().getResource("/logback.xml"));
      Object root = contextType.getMethod("getLogger", String.class).invoke(logging, "ROOT");
      Object appender =
          root.getClass().getMethod("getAppender", String.class).invoke(root, "ARGUSLOG");
      return appender.getClass().getMethod("getMinLevel").invoke(appender);
    } finally {
      contextType.getMethod("stop").invoke(logging);
      if (previous == null) {
        System.clearProperty("ARGUSLOG_LOG_LEVEL");
      } else {
        System.setProperty("ARGUSLOG_LOG_LEVEL", previous);
      }
    }
  }

  /** Only the given variables are visible, whatever the machine running the test exports. */
  private static ApplicationContext contextWith(Map<String, String> variables) {
    return ApplicationContext.builder()
        .environmentVariableIncludes("NONE")
        .propertySources(MicronautIngestLauncher.environmentVariables(variables))
        .start();
  }
}

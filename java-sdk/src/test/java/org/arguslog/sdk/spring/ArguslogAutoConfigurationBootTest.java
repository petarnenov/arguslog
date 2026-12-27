package org.arguslog.sdk.spring;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.testsupport.EventSink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

class ArguslogAutoConfigurationBootTest {

  @AfterEach
  void closeSdk() {
    Arguslog.close();
  }

  @Test
  void startsInARealSpringApplication() {
    try (EventSink sink = EventSink.accepting()) {
      try (ConfigurableApplicationContext context =
          new SpringApplicationBuilder(Application.class)
              .web(WebApplicationType.NONE)
              .logStartupInfo(false)
              .run("--arguslog.dsn=" + sink.dsn(), "--arguslog.environment=boot-test")) {
        assertThat(context.getBean(ArguslogAutoConfiguration.class)).isNotNull();

        Arguslog.captureException(new IllegalStateException("boot"));
      }

      JsonNode event = sink.awaitEvents(1).get(0);
      assertThat(event.path("environment").asText()).isEqualTo("boot-test");
      assertThat(Arguslog.getClient()).isNull();
    }
  }

  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  static class Application {}
}

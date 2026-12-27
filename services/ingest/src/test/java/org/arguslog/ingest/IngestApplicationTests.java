package org.arguslog.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import java.util.Map;
import org.arguslog.ingest.application.port.EventStreamPublisher;
import org.arguslog.ingest.application.port.MonthlyQuotaCounter;
import org.arguslog.ingest.application.port.ProjectAuthenticator;
import org.arguslog.ingest.application.port.ProjectQuotaContext;
import org.arguslog.ingest.application.port.QuotaEnforcer;
import org.arguslog.ingest.characterisation.support.ClosedPort;
import org.junit.jupiter.api.Test;

class IngestApplicationTests {

  @Test
  void contextLoads() {
    try (ApplicationContext context =
        ApplicationContext.run(
            Map.of(
                "datasources.default.url",
                "jdbc:postgresql://127.0.0.1:" + ClosedPort.find() + "/none",
                "redis.uri",
                "redis://127.0.0.1:" + ClosedPort.find()))) {
      for (Class<?> port :
          new Class<?>[] {
            ProjectAuthenticator.class,
            QuotaEnforcer.class,
            EventStreamPublisher.class,
            ProjectQuotaContext.class,
            MonthlyQuotaCounter.class
          }) {
        assertThat(context.getBean(port)).isNotNull();
      }
    }
  }
}

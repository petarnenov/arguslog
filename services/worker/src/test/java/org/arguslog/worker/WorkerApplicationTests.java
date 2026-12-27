package org.arguslog.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import java.util.List;
import java.util.Map;
import org.arguslog.worker.alert.application.port.AlertContextResolver;
import org.arguslog.worker.alert.application.port.AlertDestinationRepository;
import org.arguslog.worker.alert.application.port.AlertRuleRepository;
import org.arguslog.worker.alert.application.port.EventReadRepository;
import org.arguslog.worker.alert.application.port.RuleThrottle;
import org.arguslog.worker.alert.application.port.UserAlertRoutingLookup;
import org.arguslog.worker.event.application.port.EventStore;
import org.arguslog.worker.event.application.port.PersistedEventPublisher;
import org.arguslog.worker.retention.application.port.OrgRetentionRepository;
import org.arguslog.worker.retention.application.port.RetentionPurgeRepository;
import org.arguslog.worker.stream.adapter.in.redis.RedisStreamConsumer;
import org.arguslog.worker.support.WorkerContexts;
import org.arguslog.worker.symbolication.application.port.SourceMapStore;
import org.arguslog.worker.symbolication.application.port.SymbolicationRepository;
import org.arguslog.worker.tier.application.port.TierExpiryRepository;
import org.junit.jupiter.api.Test;

class WorkerApplicationTests {

  // Nothing listens on these addresses: the context must start without a database or Redis.
  private static final Map<String, String> UNREACHABLE =
      Map.of(
          "DATABASE_URL", "jdbc:postgresql://127.0.0.1:1/arguslog",
          "REDIS_URL", "redis://127.0.0.1:1",
          "ARGUSLOG_WORKER_STREAM_ENABLED", "false",
          "ARGUSLOG_WORKER_ALERTS_STREAM_ENABLED", "false");

  @Test
  void contextLoads() {
    try (ApplicationContext context = WorkerContexts.builder(UNREACHABLE).start()) {
      List<Class<?>> ports =
          List.of(
              EventStore.class,
              EventReadRepository.class,
              AlertRuleRepository.class,
              AlertDestinationRepository.class,
              AlertContextResolver.class,
              UserAlertRoutingLookup.class,
              PersistedEventPublisher.class,
              RuleThrottle.class,
              SymbolicationRepository.class,
              SourceMapStore.class,
              OrgRetentionRepository.class,
              RetentionPurgeRepository.class,
              TierExpiryRepository.class);

      assertThat(ports).allSatisfy(port -> assertThat(context.getBean(port)).isNotNull());
      assertThat(context.getBeansOfType(RedisStreamConsumer.class)).isEmpty();
      // Guards the other tests: ingest's beans must not leak into a worker context.
      assertThat(context.getAllBeanDefinitions())
          .noneMatch(bean -> bean.getBeanType().getName().startsWith("org.arguslog.ingest"));
    }
  }
}

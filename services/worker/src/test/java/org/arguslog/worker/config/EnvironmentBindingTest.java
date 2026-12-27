package org.arguslog.worker.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import io.micronaut.context.ApplicationContext;
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.arguslog.crypto.AesGcmSecretCipher;
import org.arguslog.crypto.SecretCipher;
import org.arguslog.operations.selfmonitoring.ArguslogSettings;
import org.arguslog.storage.R2Properties;
import org.arguslog.worker.alert.adapter.in.redis.AlertStreamProperties;
import org.arguslog.worker.alert.adapter.in.redis.PersistedEventListener;
import org.arguslog.worker.alert.adapter.out.AlertsProperties;
import org.arguslog.worker.alert.adapter.out.email.EmailProperties;
import org.arguslog.worker.alert.adapter.out.telegram.TelegramProperties;
import org.arguslog.worker.event.adapter.in.redis.RedisStreamEventListener;
import org.arguslog.worker.event.adapter.in.redis.RedisStreamProperties;
import org.arguslog.worker.stream.adapter.in.redis.RedisStreamConsumer;
import org.arguslog.worker.stream.adapter.in.redis.StreamReclaimProperties;
import org.arguslog.worker.support.WorkerContexts;
import org.junit.jupiter.api.Test;

/**
 * Every environment variable and its default. The contexts start with no server to reach, where the
 * consumers only retry.
 */
class EnvironmentBindingTest {

  private static final String SECRET_KEY =
      Base64.getEncoder()
          .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

  @Test
  void defaultsApplyWhenOnlyTheSecretKeyIsSet() {
    try (ApplicationContext context =
        WorkerContexts.builder(Map.of("ARGUSLOG_ALERTS_SECRET_KEY", SECRET_KEY)).start()) {
      HikariDataSource pool = pool(context);
      assertThat(pool.getJdbcUrl()).isEqualTo("jdbc:postgresql://localhost:5432/arguslog");
      assertThat(pool.getUsername()).isEqualTo("arguslog");
      assertThat(pool.getPassword()).isEqualTo("arguslog");
      assertThat(property(context, "redis.uri")).isEqualTo("redis://localhost:6379");
      assertThat(property(context, "micronaut.server.port")).isEqualTo("8082");

      String host = System.getenv("HOSTNAME");
      assertThat(context.getBean(RedisStreamProperties.class))
          .isEqualTo(
              new RedisStreamProperties(
                  "events:incoming",
                  "worker",
                  Objects.requireNonNullElse(host, "worker-1"),
                  50,
                  Duration.ofMillis(1000)));
      assertThat(context.getBean(AlertStreamProperties.class))
          .isEqualTo(
              new AlertStreamProperties(
                  "events:persisted",
                  "worker-alerts",
                  Objects.requireNonNullElse(host, "worker-alerts-1"),
                  25,
                  Duration.ofMillis(1000)));
      assertThat(context.getBean(StreamReclaimProperties.class))
          .isEqualTo(
              new StreamReclaimProperties(Duration.ofMinutes(5), Duration.ofSeconds(30), 100));

      assertThat(property(context, "arguslog.retention.dry-run")).isEqualTo("true");
      assertThat(property(context, "arguslog.retention.batch-size")).isEqualTo("10000");
      assertThat(context.getBean(R2Properties.class))
          .isEqualTo(
              new R2Properties(
                  "http://localhost:9000", "arguslog-sourcemaps", "minioadmin", "minioadmin"));
      assertThat(context.getBean(AlertsProperties.class).dashboardBaseUrl())
          .isEqualTo("http://localhost:5173");
      assertThat(context.getBean(EmailProperties.class).from()).isEqualTo("alerts@arguslog.local");

      ArguslogSettings settings = context.getBean(ArguslogSettings.class);
      assertThat(settings.dsn()).isNull();
      assertThat(settings.environment()).isEqualTo("dev");
      assertThat(settings.release()).isEqualTo("0.0.1-SNAPSHOT");

      assertThat(context.getBeansOfType(RedisStreamConsumer.class)).hasSize(2);
    }
  }

  @Test
  void aMissingSecretKeyFallsBackToTheBuiltInDevKey() {
    byte[] encrypted =
        new AesGcmSecretCipher("").encrypt("config".getBytes(StandardCharsets.UTF_8));

    try (ApplicationContext context = WorkerContexts.builder(Map.of()).start()) {
      assertThat(context.getBean(SecretCipher.class).decrypt(encrypted))
          .asString(StandardCharsets.UTF_8)
          .isEqualTo("config");
    }
  }

  @Test
  void aProviderCredentialThatIsNotSetIsEmpty() {
    Map<String, String> noConsumers =
        Map.of(
            "ARGUSLOG_WORKER_STREAM_ENABLED", "false",
            "ARGUSLOG_WORKER_ALERTS_STREAM_ENABLED", "false");
    try (ApplicationContext context = WorkerContexts.builder(noConsumers).start()) {
      assertThat(context.getBean(TelegramProperties.class).botToken()).isEmpty();
      assertThat(context.getBean(EmailProperties.class).apiKey()).isEmpty();
    }
  }

  @Test
  void everyVariableIsBound() {
    Map<String, String> variables = new HashMap<>();
    variables.put("PORT", "9099");
    variables.put("DATABASE_URL", "jdbc:postgresql://127.0.0.1:1/other");
    variables.put("DATABASE_USER", "test-user");
    variables.put("DATABASE_PASSWORD", "test-password");
    variables.put("REDIS_URL", "redis://127.0.0.1:1");
    variables.put("HOSTNAME", "replica-7");
    variables.put("RETENTION_DRY_RUN", "false");
    variables.put("RETENTION_BATCH_SIZE", "77");
    variables.put("R2_ENDPOINT", "http://127.0.0.1:1");
    variables.put("R2_BUCKET", "test-bucket");
    variables.put("R2_ACCESS_KEY", "test-access");
    variables.put("R2_SECRET_KEY", "test-secret");
    variables.put("ALERTS_DASHBOARD_BASE_URL", "https://dashboard.example.test");
    variables.put("TELEGRAM_BOT_TOKEN", "test-bot");
    variables.put("RESEND_API_KEY", "test-key");
    variables.put("RESEND_FROM", "from@example.test");
    variables.put("ARGUSLOG_ENVIRONMENT", "test-env");
    variables.put("ARGUSLOG_RELEASE", "1.2.3");
    variables.put("ARGUSLOG_WORKER_RECLAIM_MIN_IDLE", "7s");
    variables.put("ARGUSLOG_WORKER_RECLAIM_INTERVAL", "3s");
    variables.put("ARGUSLOG_WORKER_RECLAIM_PAGE_SIZE", "9");
    variables.put("ARGUSLOG_ALERTS_SECRET_KEY", SECRET_KEY);

    try (ApplicationContext context = WorkerContexts.builder(variables).start()) {
      HikariDataSource pool = pool(context);
      assertThat(pool.getJdbcUrl()).isEqualTo("jdbc:postgresql://127.0.0.1:1/other");
      assertThat(pool.getUsername()).isEqualTo("test-user");
      assertThat(pool.getPassword()).isEqualTo("test-password");
      assertThat(property(context, "redis.uri")).isEqualTo("redis://127.0.0.1:1");
      assertThat(property(context, "micronaut.server.port")).isEqualTo("9099");
      assertThat(context.getBean(RedisStreamProperties.class).consumerName())
          .isEqualTo("replica-7");
      assertThat(context.getBean(AlertStreamProperties.class).consumerName())
          .isEqualTo("replica-7");
      assertThat(context.getBean(StreamReclaimProperties.class))
          .isEqualTo(new StreamReclaimProperties(Duration.ofSeconds(7), Duration.ofSeconds(3), 9));
      assertThat(property(context, "arguslog.retention.dry-run")).isEqualTo("false");
      assertThat(property(context, "arguslog.retention.batch-size")).isEqualTo("77");
      assertThat(context.getBean(R2Properties.class))
          .isEqualTo(
              new R2Properties("http://127.0.0.1:1", "test-bucket", "test-access", "test-secret"));
      assertThat(context.getBean(AlertsProperties.class).dashboardBaseUrl())
          .isEqualTo("https://dashboard.example.test");
      assertThat(context.getBean(TelegramProperties.class).botToken()).isEqualTo("test-bot");
      assertThat(context.getBean(EmailProperties.class).apiKey()).isEqualTo("test-key");
      assertThat(context.getBean(EmailProperties.class).from()).isEqualTo("from@example.test");
      assertThat(context.getBean(ArguslogSettings.class).environment()).isEqualTo("test-env");
      assertThat(context.getBean(ArguslogSettings.class).release()).isEqualTo("1.2.3");
    }
  }

  @Test
  void unusableStreamSettingsFallBackToTheDefaults() {
    Map<String, String> variables = new HashMap<>();
    for (String prefix : new String[] {"ARGUSLOG_WORKER_", "ARGUSLOG_WORKER_ALERTS_"}) {
      variables.put(prefix + "STREAM_KEY", " ");
      variables.put(prefix + "CONSUMER_GROUP", " ");
      variables.put(prefix + "CONSUMER_NAME", " ");
      variables.put(prefix + "BATCH_SIZE", "0");
      variables.put(prefix + "POLL_TIMEOUT", "0s");
    }
    variables.put("ARGUSLOG_WORKER_RECLAIM_MIN_IDLE", "-1s");
    variables.put("ARGUSLOG_WORKER_RECLAIM_INTERVAL", "-1s");
    variables.put("ARGUSLOG_WORKER_RECLAIM_PAGE_SIZE", "0");

    try (ApplicationContext context = WorkerContexts.builder(variables).start()) {
      assertThat(context.getBean(RedisStreamProperties.class))
          .isEqualTo(
              new RedisStreamProperties(
                  "events:incoming", "worker", "worker-1", 50, Duration.ofSeconds(1)));
      assertThat(context.getBean(AlertStreamProperties.class))
          .isEqualTo(
              new AlertStreamProperties(
                  "events:persisted",
                  "worker-alerts",
                  "worker-alerts-1",
                  25,
                  Duration.ofSeconds(1)));
      assertThat(context.getBean(StreamReclaimProperties.class))
          .isEqualTo(
              new StreamReclaimProperties(Duration.ofMinutes(5), Duration.ofSeconds(30), 100));
    }
  }

  @Test
  void alertSecretKeyDecryptsWhatApiEncrypted() {
    byte[] encrypted =
        new AesGcmSecretCipher(SECRET_KEY).encrypt("config".getBytes(StandardCharsets.UTF_8));

    try (ApplicationContext context =
        WorkerContexts.builder(Map.of("ARGUSLOG_ALERTS_SECRET_KEY", SECRET_KEY)).start()) {
      assertThat(context.getBean(SecretCipher.class).decrypt(encrypted))
          .asString(StandardCharsets.UTF_8)
          .isEqualTo("config");
    }
  }

  @Test
  void theEventStreamFlagSwitchesOnlyTheEventConsumer() {
    assertConsumers("false", "true", 1, false, true);
  }

  @Test
  void theAlertStreamFlagSwitchesOnlyTheAlertConsumer() {
    assertConsumers("true", "false", 1, true, false);
  }

  @Test
  void bothFlagsOffLeaveNoConsumer() {
    assertConsumers("false", "false", 0, false, false);
  }

  private static void assertConsumers(
      String events, String alerts, int consumers, boolean eventListener, boolean alertListener) {
    Map<String, String> variables =
        Map.of(
            "ARGUSLOG_WORKER_STREAM_ENABLED", events,
            "ARGUSLOG_WORKER_ALERTS_STREAM_ENABLED", alerts,
            "ARGUSLOG_ALERTS_SECRET_KEY", SECRET_KEY);
    try (ApplicationContext context = WorkerContexts.builder(variables).start()) {
      assertThat(context.getBeansOfType(RedisStreamConsumer.class)).hasSize(consumers);
      assertThat(context.containsBean(RedisStreamEventListener.class)).isEqualTo(eventListener);
      assertThat(context.containsBean(PersistedEventListener.class)).isEqualTo(alertListener);
    }
  }

  private static HikariDataSource pool(ApplicationContext context) {
    return (HikariDataSource)
        DelegatingDataSource.unwrapDataSource(context.getBean(DataSource.class));
  }

  private static String property(ApplicationContext context, String name) {
    return context.getRequiredProperty(name, String.class);
  }
}

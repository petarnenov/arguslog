package org.arguslog.worker.event.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import java.time.Instant;
import java.util.Map;
import org.arguslog.worker.event.domain.PersistedEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Testcontainers
class RedisPersistedEventPublisherTest {

  private static final String STREAM = "persisted-under-test";
  private static final Instant FIRST = Instant.parse("2026-05-05T10:00:00Z");
  private static final Instant LAST = Instant.parse("2026-05-05T12:00:00Z");

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  private static RedisClient client;
  private static StatefulRedisConnection<String, String> connection;

  @BeforeAll
  static void boot() {
    client = RedisClient.create("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
    connection = client.connect();
  }

  @AfterAll
  static void stop() {
    if (connection != null) connection.close();
    if (client != null) client.shutdown();
  }

  @BeforeEach
  void clean() {
    connection.sync().flushall();
  }

  @Test
  void publishesEveryFieldWithTheTagsAsJson() {
    publish(new ObjectMapper(), Map.of("env", "prod"));

    assertThat(publishedFields())
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "issueId", "7",
                "projectId", "101",
                "level", "error",
                "newIssue", "true",
                "occurrenceCount", "3",
                "firstSeenAt", "2026-05-05T10:00:00Z",
                "lastSeenAt", "2026-05-05T12:00:00Z",
                "tags", "{\"env\":\"prod\"}"));
  }

  @Test
  void noTagsArePublishedAsAnEmptyObject() {
    publish(new ObjectMapper(), Map.of());

    assertThat(publishedFields()).containsEntry("tags", "{}");
  }

  @Test
  void tagsThatCannotBeEncodedDoNotStopTheEvent() {
    ObjectMapper failing = mock(ObjectMapper.class);
    when(failing.writeValueAsString(any())).thenThrow(mock(JacksonException.class));

    publish(failing, Map.of("env", "prod"));

    assertThat(publishedFields()).containsEntry("issueId", "7").containsEntry("tags", "{}");
  }

  private static void publish(ObjectMapper mapper, Map<String, String> tags) {
    new RedisPersistedEventPublisher(() -> connection, mapper, STREAM)
        .publish(new PersistedEvent(7L, 101L, "error", true, 3L, FIRST, LAST, tags));
  }

  private static Map<String, String> publishedFields() {
    var entries = connection.sync().xrange(STREAM, Range.unbounded());
    assertThat(entries).hasSize(1);
    return entries.getFirst().getBody();
  }
}

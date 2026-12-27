package org.arguslog.worker.characterisation.support;

import io.lettuce.core.Consumer;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.XGroupCreateArgs;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.models.stream.PendingMessage;
import java.util.List;
import java.util.Map;

/** The two streams the worker consumes, seen from outside it. */
public final class Streams implements AutoCloseable {

  public static final String INCOMING = "events:incoming";
  public static final String INCOMING_GROUP = "worker";
  public static final String PERSISTED = "events:persisted";
  public static final String PERSISTED_GROUP = "worker-alerts";

  private final RedisClient client;
  private final StatefulRedisConnection<String, String> connection;

  Streams(String redisUrl) {
    client = RedisClient.create(redisUrl);
    connection = client.connect();
  }

  public String publish(String stream, Map<String, String> fields) {
    return connection.sync().xadd(stream, fields);
  }

  public List<Map<String, String>> entries(String stream) {
    return connection.sync().xrange(stream, Range.unbounded()).stream()
        .map(StreamMessage::getBody)
        .toList();
  }

  /** Delivers what is waiting to a consumer that never acknowledges, as a killed replica would. */
  @SuppressWarnings("unchecked") // generic varargs of the client API
  public void leaveToDeadConsumer(String stream, String group) {
    connection
        .sync()
        .xgroupCreate(
            XReadArgs.StreamOffset.from(stream, "0"), group, XGroupCreateArgs.Builder.mkstream());
    connection
        .sync()
        .xreadgroup(
            Consumer.from(group, "dead-replica"), XReadArgs.StreamOffset.lastConsumed(stream));
  }

  /** The group's consumers, as Redis describes them. */
  public String consumers(String stream, String group) {
    return String.valueOf(connection.sync().xinfoConsumers(stream, group));
  }

  /** Delivered but not acknowledged. */
  public List<PendingMessage> pending(String stream, String group) {
    return connection.sync().xpending(stream, group, Range.unbounded(), Limit.from(100));
  }

  public List<String> pendingIds(String stream, String group) {
    return pending(stream, group).stream().map(PendingMessage::getId).toList();
  }

  @Override
  public void close() {
    connection.close();
    client.shutdown();
  }
}

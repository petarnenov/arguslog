package org.arguslog.sdk.micronaut.testsupport;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.arguslog.sdk.Arguslog;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A local ingest endpoint that keeps what the SDK sends. */
public final class EventSink implements AutoCloseable {

  private static final Duration TIMEOUT = Duration.ofSeconds(20);
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final List<Event> events = new ArrayList<>();
  private final String key = "fake-key-" + UUID.randomUUID();
  private final AtomicInteger markers = new AtomicInteger();
  private final Duration latency;
  private final HttpServer server;

  public EventSink() {
    this(Duration.ZERO);
  }

  public EventSink(Duration latency) {
    this.latency = latency;
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
    server.createContext(
        "/",
        exchange -> {
          String body =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          simulateLatency();
          add(new Event(body, JSON.readTree(body)));
          exchange.sendResponseHeaders(202, -1);
          exchange.close();
        });
    server.start();
  }

  public String dsn() {
    return "arguslog://" + key + "@127.0.0.1:" + server.getAddress().getPort() + "/api/1";
  }

  public synchronized List<Event> events() {
    return List.copyOf(events);
  }

  public Event await(Predicate<Event> wanted) {
    long deadline = System.nanoTime() + TIMEOUT.toNanos();
    synchronized (this) {
      while (true) {
        for (Event event : events) {
          if (wanted.test(event)) {
            return event;
          }
        }
        long left = Duration.ofNanos(deadline - System.nanoTime()).toMillis();
        if (left <= 0) {
          throw new AssertionError("no matching event arrived, got " + events);
        }
        try {
          wait(left);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          throw new AssertionError(interrupted);
        }
      }
    }
  }

  public Event awaitAny() {
    return await(event -> true);
  }

  /**
   * Every event captured so far. A marker event is sent last; the client delivers in order, so
   * whatever was queued before it has arrived when it does. Markers are numbered because the SDK
   * can mask a random UUID as a card number.
   */
  public List<Event> settledEvents() {
    String marker = "marker-" + markers.incrementAndGet();
    Arguslog.captureException(new IllegalStateException(marker));
    await(event -> event.message().equals(marker));
    return events().stream().filter(event -> !event.message().startsWith("marker-")).toList();
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void simulateLatency() {
    try {
      Thread.sleep(latency);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  private synchronized void add(Event event) {
    events.add(event);
    notifyAll();
  }

  public record Event(String body, JsonNode json) {

    public String level() {
      return json.path("level").asString("");
    }

    public String type() {
      return exception().path("type").asString("");
    }

    public String message() {
      return exception().path("value").asString("");
    }

    public String stack() {
      return exception().path("stacktrace").path("raw").asString("");
    }

    public String tag(String name) {
      return json.path("tags").path(name).asString(null);
    }

    public String field(String name) {
      return json.path(name).asString(null);
    }

    private JsonNode exception() {
      return json.path("exception").path("values").path(0);
    }

    @Override
    public String toString() {
      return level() + " " + type() + " " + message() + " " + json.path("tags");
    }
  }
}

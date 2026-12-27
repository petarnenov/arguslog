package org.arguslog.sdk.testsupport;

import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** A local ingest stand-in that records every received event. */
public final class EventSink implements AutoCloseable {

  private static final Duration DEADLINE = Duration.ofSeconds(10);

  private final ObjectMapper json = new ObjectMapper();
  private final List<JsonNode> events = new CopyOnWriteArrayList<>();
  private final CountDownLatch responses = new CountDownLatch(1);
  private final ExecutorService executor = Executors.newCachedThreadPool();
  private final HttpServer server;
  private final boolean holdFirstResponse;

  private EventSink(boolean holdFirstResponse) {
    this.holdFirstResponse = holdFirstResponse;
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    server.createContext("/", this::receive);
    server.setExecutor(executor);
    server.start();
  }

  public static EventSink accepting() {
    return new EventSink(false);
  }

  /** Records the first event at once but answers it only after {@link #release()}. */
  public static EventSink holdingFirstResponse() {
    return new EventSink(true);
  }

  public String dsn() {
    return "arguslog://fake-"
        + UUID.randomUUID()
        + "@127.0.0.1:"
        + server.getAddress().getPort()
        + "/api/101";
  }

  public void release() {
    responses.countDown();
  }

  public List<JsonNode> awaitEvents(int count) {
    await().atMost(DEADLINE).until(() -> events.size() >= count);
    return List.copyOf(events);
  }

  public List<JsonNode> events() {
    return List.copyOf(events);
  }

  private void receive(HttpExchange exchange) throws IOException {
    events.add(json.readTree(exchange.getRequestBody().readAllBytes()));
    if (holdFirstResponse && events.size() == 1) {
      awaitRelease();
    }
    exchange.sendResponseHeaders(202, -1);
    exchange.close();
  }

  private void awaitRelease() {
    try {
      responses.await(DEADLINE.toSeconds() * 3, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public void close() {
    release();
    server.stop(0);
    executor.shutdownNow();
  }
}

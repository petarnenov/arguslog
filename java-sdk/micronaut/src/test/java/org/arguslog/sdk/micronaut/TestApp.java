package org.arguslog.sdk.micronaut;

import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.server.EmbeddedServer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.arguslog.sdk.micronaut.testsupport.EventSink;

/** A real Micronaut application on a Netty server with a random port. */
final class TestApp implements AutoCloseable {

  private static final Duration TIMEOUT = Duration.ofSeconds(20);

  private final EmbeddedServer server;
  private final HttpClient client = HttpClient.newHttpClient();

  private TestApp(EmbeddedServer server) {
    this.server = server;
  }

  static TestApp start(String app, Map<String, Object> properties) {
    Map<String, Object> all = new HashMap<>(properties);
    all.put("test.app", app);
    all.put("micronaut.server.port", -1);
    return new TestApp(ApplicationContext.run(EmbeddedServer.class, all));
  }

  static TestApp reportingTo(EventSink sink, String app) {
    return start(app, Map.of("arguslog.dsn", sink.dsn()));
  }

  ApplicationContext context() {
    return server.getApplicationContext();
  }

  <T> T bean(Class<T> type) {
    return context().getBean(type);
  }

  int port() {
    return server.getPort();
  }

  URI uri(String path) {
    return URI.create("http://127.0.0.1:" + port() + path);
  }

  Reply get(String path) {
    return send(HttpRequest.newBuilder(uri(path)));
  }

  Reply postJson(String path, String body) {
    return send(
        HttpRequest.newBuilder(uri(path))
            .header("content-type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)));
  }

  private Reply send(HttpRequest.Builder request) {
    try {
      HttpResponse<String> response =
          client.send(request.timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofString());
      return new Reply(response.statusCode(), response.body());
    } catch (IOException aborted) {
      return new Reply(-1, aborted.getClass().getSimpleName());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new AssertionError(interrupted);
    }
  }

  @Override
  public void close() {
    client.shutdownNow();
    server.close();
  }

  record Reply(int status, String body) {}
}

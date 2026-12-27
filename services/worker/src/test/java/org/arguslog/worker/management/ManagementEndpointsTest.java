package org.arguslog.worker.management;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.health.HealthStatus;
import io.micronaut.management.endpoint.health.HealthEndpoint;
import io.micronaut.management.health.indicator.HealthCheckType;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.web.router.Router;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.arguslog.worker.characterisation.support.WorkerService;
import org.arguslog.worker.support.WorkerContexts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

class ManagementEndpointsTest {

  private static final String ACTUATOR_JSON = "application/vnd.spring-boot.actuator.v3+json";
  private static final String UNREACHABLE_DATABASE = "jdbc:postgresql://127.0.0.1:1/arguslog";
  private static final String UNREACHABLE_REDIS = "redis://127.0.0.1:1";
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final ObjectMapper JSON = new ObjectMapper();

  private static WorkerService dependencies;
  private static EmbeddedServer server;

  @BeforeAll
  static void start() {
    dependencies = WorkerService.prepare();
    server = WorkerContexts.serve(dependencies.settings());
  }

  @AfterAll
  static void stop() {
    if (server != null) server.getApplicationContext().close();
    if (dependencies != null) dependencies.close();
  }

  @Test
  void theAggregateHealthIsUpWithoutDetails() {
    assertHealth(server, "/actuator/health", 200, aggregateBody("UP"));
  }

  @Test
  void theProbesAreUpWithoutDetails() {
    assertProbesUp(server);
  }

  @Test
  void aDatabaseOutageShowsInTheAggregate() {
    onDegraded(
        Map.of("DATABASE_URL", UNREACHABLE_DATABASE),
        degraded -> assertHealth(degraded, "/actuator/health", 503, aggregateBody("DOWN")));
  }

  @Test
  void aRedisOutageShowsInTheAggregate() {
    onDegraded(
        Map.of("REDIS_URL", UNREACHABLE_REDIS),
        degraded -> assertHealth(degraded, "/actuator/health", 503, aggregateBody("DOWN")));
  }

  @Test
  void aDatabaseOutageLeavesTheProbesUp() {
    onDegraded(
        Map.of("DATABASE_URL", UNREACHABLE_DATABASE), ManagementEndpointsTest::assertProbesUp);
  }

  @Test
  void aRedisOutageLeavesTheProbesUp() {
    onDegraded(Map.of("REDIS_URL", UNREACHABLE_REDIS), ManagementEndpointsTest::assertProbesUp);
  }

  /** Asked through the endpoint bean, so that the verdict is checked apart from its encoding. */
  @Test
  void aDependencyOutageDoesNotChangeTheProbeVerdict() {
    Map<String, String> unreachable =
        Map.of("DATABASE_URL", UNREACHABLE_DATABASE, "REDIS_URL", UNREACHABLE_REDIS);

    onDegraded(
        unreachable,
        degraded -> {
          assertThat(verdict(degraded, HealthCheckType.LIVENESS)).isEqualTo(HealthStatus.UP);
          assertThat(verdict(degraded, HealthCheckType.READINESS)).isEqualTo(HealthStatus.UP);
        });
  }

  @Test
  void errorBodiesCarryOnlyTheFixedFields() {
    assertError("GET", "/", 404, "Not Found");
    assertError("GET", "/actuator/env", 404, "Not Found");
    assertError("GET", "/actuator/beans", 404, "Not Found");
    assertError("GET", "/actuator/loggers", 404, "Not Found");
    assertError("POST", "/actuator/health", 405, "Method Not Allowed");
  }

  private static void onDegraded(
      Map<String, String> unreachable, Consumer<EmbeddedServer> assertions) {
    Map<String, String> settings = new HashMap<>(dependencies.settings());
    settings.putAll(unreachable);
    EmbeddedServer degraded = WorkerContexts.serve(settings);
    try {
      assertions.accept(degraded);
    } finally {
      degraded.getApplicationContext().close();
    }
  }

  private static HealthStatus verdict(EmbeddedServer target, HealthCheckType type) {
    HealthEndpoint health = target.getApplicationContext().getBean(HealthEndpoint.class);
    return Mono.from(health.getHealth(null, type)).block(Duration.ofSeconds(40)).getStatus();
  }

  private static void assertProbesUp(EmbeddedServer target) {
    assertHealth(target, "/actuator/health/liveness", 200, "{\"status\":\"UP\"}");
    assertHealth(target, "/actuator/health/readiness", 200, "{\"status\":\"UP\"}");
  }

  private static void assertHealth(EmbeddedServer target, String path, int status, String body) {
    HttpResponse<String> response = send(target, "GET", path);

    assertThat(response.statusCode()).as(path).isEqualTo(status);
    assertThat(response.body()).as(path).isEqualTo(body);
    assertThat(response.headers().firstValue("content-type")).contains(ACTUATOR_JSON);
  }

  private static String aggregateBody(String status) {
    return "{\"status\":\"" + status + "\",\"groups\":[\"liveness\",\"readiness\"]}";
  }

  private static void assertError(String method, String path, int status, String error) {
    HttpResponse<String> response = send(server, method, path);

    assertThat(response.statusCode()).as(path).isEqualTo(status);
    Map<?, ?> body = JSON.readValue(response.body(), Map.class);
    assertThat(body.keySet().stream().map(String::valueOf))
        .containsExactly("timestamp", "status", "error", "path");
    assertThat(body.get("status")).isEqualTo(status);
    assertThat(body.get("error")).isEqualTo(error);
    assertThat(body.get("path")).isEqualTo(path);
  }

  @Test
  void onlyTheManagementEndpointsAreRouted() {
    assertThat(
            server
                .getApplicationContext()
                .getBean(Router.class)
                .uriRoutes()
                .map(route -> route.getUriMatchTemplate().toPathString()))
        .isNotEmpty()
        .allMatch(path -> path.startsWith("/actuator/"))
        .allMatch(path -> path.matches("/actuator/(health|info|metrics).*"));
  }

  private static HttpResponse<String> send(EmbeddedServer target, String method, String path) {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + target.getPort() + path))
            .method(method, HttpRequest.BodyPublishers.noBody())
            .timeout(Duration.ofSeconds(90))
            .build();
    try {
      return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}

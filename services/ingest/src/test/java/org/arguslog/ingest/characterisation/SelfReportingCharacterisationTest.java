package org.arguslog.ingest.characterisation;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.arguslog.ingest.characterisation.support.ClosedPort;
import org.arguslog.ingest.characterisation.support.IngestService;
import org.arguslog.ingest.characterisation.support.Reply;
import org.arguslog.ingest.characterisation.support.SeededProject;
import org.arguslog.sdk.Arguslog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** An unhandled error of an ingest that reports to a DSN, with Redis down. */
class SelfReportingCharacterisationTest {

  private static final Duration DEADLINE = Duration.ofSeconds(20);
  private static final String REPORTS = "/api/1/events";
  private static final String MARKER = "settled-marker";

  private final WireMockServer reports = new WireMockServer(wireMockConfig().dynamicPort());

  @BeforeEach
  void startSink() {
    Arguslog.close();
    reports.start();
    reports.stubFor(post(urlEqualTo(REPORTS)).willReturn(aResponse().withStatus(202)));
  }

  @AfterEach
  void stopSink() {
    Arguslog.close();
    reports.stop();
  }

  @Test
  void anUnhandledRouteErrorIsDeliveredOnceAndAnsweredAsWithoutTheSdk() {
    try (IngestService ingest = redislessIngest("self-key")) {
      SeededProject project = SeededProject.create(ingest.database(), "reported");

      Reply reply = accept(ingest, project);

      // RedisOutageCharacterisationTest pins the same answer with the SDK off.
      FixedServerError.assertAnswered(reply, project.eventsPath());
      assertThat(reportsSoFar())
          .singleElement()
          .satisfies(report -> assertThat(body(report)).contains("RedisStreamEventPublisher"));
    }
  }

  @Test
  void ingestReportingToItselfMakesOneNewReportPerFailedRequest() {
    int forwardedReports = 5;
    try (IngestService ingest = redislessIngest("public-key-itself")) {
      SeededProject project = SeededProject.create(ingest.database(), "itself");
      assertThat(project.eventsPath()).isEqualTo(REPORTS);
      forwardBackToIngest(ingest, forwardedReports);

      accept(ingest, project);
      // The last forwarded report fails too, so its own report ends the chain at the sink.
      await(() -> reports.getAllServeEvents().size() > forwardedReports);

      List<ServeEvent> delivered = reportsSoFar();
      assertThat(delivered).hasSize(forwardedReports + 1);
      assertThat(delivered)
          .filteredOn(report -> report.getResponse().getStatus() == 500)
          .hasSize(forwardedReports);
    }
  }

  private IngestService redislessIngest(String publicKey) {
    return IngestService.start(
        Map.of(
            "REDIS_URL", "redis://127.0.0.1:" + ClosedPort.find(),
            "ARGUSLOG_DSN", "arguslog://" + publicKey + "@localhost:" + reports.port() + "/api/1"));
  }

  private static Reply accept(IngestService ingest, SeededProject project) {
    return ingest
        .http()
        .header("X-Arguslog-Auth", "Arguslog DSN " + project.publicKey())
        .post(project.eventsPath(), "{}");
  }

  private void forwardBackToIngest(IngestService ingest, int count) {
    String state = Scenario.STARTED;
    for (int report = 1; report <= count; report++) {
      String next = "forwarded-" + report;
      reports.stubFor(
          post(urlEqualTo(REPORTS))
              .inScenario("self-reporting")
              .whenScenarioStateIs(state)
              .willSetStateTo(next)
              .willReturn(aResponse().proxiedFrom(ingest.http().base().toString())));
      state = next;
    }
  }

  /**
   * Every report delivered so far, oldest first. The client delivers in order, so what was queued
   * before the marker has arrived when the marker does.
   */
  private List<ServeEvent> reportsSoFar() {
    Arguslog.captureException(new IllegalStateException(MARKER));
    await(
        () ->
            reports.getAllServeEvents().stream().anyMatch(report -> body(report).contains(MARKER)));
    return reports.getAllServeEvents().reversed().stream()
        .filter(report -> !body(report).contains(MARKER))
        .toList();
  }

  private static String body(ServeEvent report) {
    return report.getRequest().getBodyAsString();
  }

  private static void await(BooleanSupplier condition) {
    long deadline = System.nanoTime() + DEADLINE.toNanos();
    while (!condition.getAsBoolean()) {
      assertThat(System.nanoTime()).as("the reports arrived in time").isLessThan(deadline);
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
    }
  }
}

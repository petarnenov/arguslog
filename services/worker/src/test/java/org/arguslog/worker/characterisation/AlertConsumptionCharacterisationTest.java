package org.arguslog.worker.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.arguslog.worker.characterisation.support.AlertSetup;
import org.arguslog.worker.characterisation.support.Database;
import org.arguslog.worker.characterisation.support.Entries;
import org.arguslog.worker.characterisation.support.Json;
import org.arguslog.worker.characterisation.support.SeededProject;
import org.arguslog.worker.characterisation.support.Streams;
import org.arguslog.worker.characterisation.support.WebhookSink;
import org.arguslog.worker.characterisation.support.WorkerService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AlertConsumptionCharacterisationTest {

  private static final Duration DEADLINE = Duration.ofSeconds(30);

  private static WorkerService worker;
  private static WebhookSink sink;
  private static Database database;
  private static Streams streams;

  @BeforeAll
  static void start() {
    sink = WebhookSink.start();
    worker = WorkerService.start();
    database = worker.database();
    streams = worker.streams();
  }

  @AfterAll
  static void stop() {
    worker.close();
    sink.close();
  }

  @Test
  void alertEntryIsSentToTheRuleWebhookSignedAndAcknowledged() throws GeneralSecurityException {
    SeededProject project = SeededProject.create(database, "alerting");
    long issueId = project.issue(database, "Checkout failed");
    long ruleId = ruleTo(project, project.orgId(), "/alerting");

    String entry = publish(Entries.alert(project.projectId(), issueId));

    WebhookSink.Delivery delivery = awaitDelivery("/alerting");
    awaitAcknowledged(entry);
    assertThat(Json.parse(delivery.body()))
        .isEqualTo(
            Json.parse(
                """
                {"alert":{"ruleId":%1$d,"ruleName":"every event","projectId":%2$d,
                 "projectSlug":"alerting","orgSlug":"alerting","issueId":%3$d,
                 "issueTitle":"Checkout failed","level":"error","occurrenceCount":3,
                 "firstSeenAt":"2026-01-02T03:04:05Z","lastSeenAt":"2026-01-02T04:05:06Z",
                 "url":"%4$s/orgs/alerting/projects/%2$d/issues/%3$d"}}
                """
                    .formatted(ruleId, project.projectId(), issueId, WorkerService.DASHBOARD_URL)));
    assertThat(delivery.headers().getFirst("Content-Type")).isEqualTo("application/json");
    assertThat(delivery.headers().getFirst("User-Agent")).isEqualTo("Arguslog/1.0");
    assertThat(delivery.headers().getFirst("X-Arguslog-Signature"))
        .isEqualTo("sha256=" + hmac("signing-key", delivery.body()));
  }

  @Test
  void eventEntryLeadsToOneAlert() {
    SeededProject project = SeededProject.create(database, "chain");
    ruleTo(project, project.orgId(), "/chain");

    streams.publish(
        Streams.INCOMING,
        Entries.event(project.projectId(), UUID.randomUUID(), "{\"message\":\"boom\"}"));

    assertThat(awaitDelivery("/chain").body()).contains("\"issueTitle\":\"boom\"");
    assertThat(sink.at("/chain")).hasSize(1);
  }

  /** The destination lookup does not check that the destination belongs to the project's org. */
  @Test
  void ruleNamingAnotherOrganisationsDestinationDeliversThere() {
    SeededProject sender = SeededProject.create(database, "sender");
    SeededProject other = SeededProject.create(database, "bystander");
    long issueId = sender.issue(database, "Sender only");
    ruleTo(sender, other.orgId(), "/bystander");

    publish(Entries.alert(sender.projectId(), issueId));

    assertThat(awaitDelivery("/bystander").body()).contains("\"orgSlug\":\"sender\"");
  }

  @Test
  void malformedAlertEntryIsAcknowledgedAndDropped() {
    SeededProject project = SeededProject.create(database, "dropping");
    long issueId = project.issue(database, "Still delivered");
    ruleTo(project, project.orgId(), "/dropping");

    String malformed = publish(Map.of("issueId", Long.toString(issueId)));
    String next = publish(Entries.alert(project.projectId(), issueId));

    awaitDelivery("/dropping");
    awaitAcknowledged(next);
    assertThat(pendingIds()).doesNotContain(malformed);
    assertThat(sink.at("/dropping")).hasSize(1);
  }

  private static long ruleTo(SeededProject project, long destinationOrgId, String path) {
    long destination =
        AlertSetup.webhookDestination(worker, destinationOrgId, sink.url(path), "signing-key");
    return AlertSetup.ruleForEveryEvent(database, project.projectId(), destination);
  }

  private static String publish(Map<String, String> fields) {
    return streams.publish(Streams.PERSISTED, fields);
  }

  private static WebhookSink.Delivery awaitDelivery(String path) {
    await().atMost(DEADLINE).untilAsserted(() -> assertThat(sink.at(path)).isNotEmpty());
    return sink.at(path).getFirst();
  }

  private static void awaitAcknowledged(String entry) {
    await().atMost(DEADLINE).untilAsserted(() -> assertThat(pendingIds()).doesNotContain(entry));
  }

  private static java.util.List<String> pendingIds() {
    return streams.pendingIds(Streams.PERSISTED, Streams.PERSISTED_GROUP);
  }

  private static String hmac(String key, String body) throws GeneralSecurityException {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
  }
}

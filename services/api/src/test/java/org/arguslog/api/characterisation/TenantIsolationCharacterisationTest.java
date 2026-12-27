package org.arguslog.api.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.arguslog.api.characterisation.support.ApiService;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.characterisation.support.Tenant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** Alpha attacks, beta is attacked. */
class TenantIsolationCharacterisationTest {

  private static ApiService api;
  private static Tenant alpha;
  private static Tenant beta;
  private static Http asAlpha;
  private static long betaDestination;
  private static long betaRule;

  @BeforeAll
  static void start() {
    api = ApiService.start();
    alpha = Tenant.create(api, "alpha");
    beta = Tenant.create(api, "beta");
    asAlpha = api.as(alpha.owner());
    Http asBeta = api.as(beta.owner());
    betaDestination =
        createdId(asBeta.post(beta.org() + "/alert-destinations", destination("beta hook")));
    betaRule = createdId(asBeta.post(beta.project() + "/alert-rules", rule(betaDestination)));
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @TestFactory
  Stream<DynamicTest> anotherTenantsProjectDoesNotExist() {
    return Stream.of(
            new String[] {"GET", "/issues"},
            new String[] {"GET", "/releases"},
            new String[] {"GET", "/keys"},
            new String[] {"GET", "/alert-rules"},
            new String[] {"POST", "/releases"},
            new String[] {"POST", "/keys"},
            new String[] {"POST", "/alert-rules"})
        .map(
            row ->
                dynamicTest(
                    String.join(" ", row),
                    () -> anotherTenantsProjectDoesNotExist(row[0], row[1])));
  }

  private void anotherTenantsProjectDoesNotExist(String method, String suffix) {
    String path = beta.project() + suffix;

    Reply reply =
        asAlpha
            .header("Content-Type", "application/json")
            .send(method, path, "{\"version\":\"x\"}");

    Replies.assertNotFound(reply, beta.projectId(), path);
  }

  @TestFactory
  Stream<DynamicTest> anotherTenantsOrganisationDoesNotExist() {
    return Stream.of("/projects", "/members", "/alert-destinations", "/me/alert-routing")
        .map(value -> dynamicTest(value, () -> anotherTenantsOrganisationDoesNotExist(value)));
  }

  private void anotherTenantsOrganisationDoesNotExist(String suffix) {
    String path = beta.org() + suffix;

    Replies.assertNotFound(asAlpha.get(path), beta.orgId(), path);
  }

  @TestFactory
  Stream<DynamicTest> anotherTenantsIssueIsInvisibleThroughOnesOwnProject() {
    return Stream.of(
            new String[] {"GET", "", "{}"},
            new String[] {"GET", "/events", "{}"},
            new String[] {"PATCH", "", "{\"status\":\"resolved\"}"},
            new String[] {"PATCH", "/assignee", "{}"},
            new String[] {"PATCH", "/ai-analysis", "{\"analysis\":\"a\",\"model\":\"m\"}"})
        .map(
            row ->
                dynamicTest(
                    String.join(" ", row),
                    () ->
                        anotherTenantsIssueIsInvisibleThroughOnesOwnProject(
                            row[0], row[1], row[2])));
  }

  private void anotherTenantsIssueIsInvisibleThroughOnesOwnProject(
      String method, String suffix, String body) {
    String path = alpha.project() + "/issues/" + beta.issueId() + suffix;

    Reply reply = asAlpha.header("Content-Type", "application/json").send(method, path, body);

    Replies.assertNotFound(reply, beta.issueId(), path);
    assertThat(api.database().value("SELECT status FROM issues WHERE id = " + beta.issueId()))
        .isEqualTo("unresolved");
  }

  @TestFactory
  Stream<DynamicTest> anotherTenantsReleaseIsNotFoundThroughOnesOwnProject() {
    return Stream.of("/issues", "/sourcemaps")
        .map(
            value ->
                dynamicTest(
                    value, () -> anotherTenantsReleaseIsNotFoundThroughOnesOwnProject(value)));
  }

  private void anotherTenantsReleaseIsNotFoundThroughOnesOwnProject(String suffix) {
    Reply reply = asAlpha.get(alpha.project() + "/releases/" + beta.releaseId() + suffix);

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.object().get("detail"))
        .isEqualTo("release " + beta.releaseId() + " not found in project " + alpha.projectId());
  }

  @Test
  void anotherTenantsDestinationIsNotFoundThroughOnesOwnOrganisation() {
    String path = alpha.org() + "/alert-destinations/" + betaDestination;

    Replies.assertNotFound(asAlpha.get(path), betaDestination, path);
    Replies.assertNotFound(asAlpha.delete(path), betaDestination, path);
  }

  @TestFactory
  Stream<DynamicTest> anotherTenantsRuleIsNotFoundThroughOnesOwnProject() {
    return Stream.of("GET", "PUT", "DELETE")
        .map(
            value ->
                dynamicTest(value, () -> anotherTenantsRuleIsNotFoundThroughOnesOwnProject(value)));
  }

  private void anotherTenantsRuleIsNotFoundThroughOnesOwnProject(String method) {
    String path = alpha.project() + "/alert-rules/" + betaRule;

    Reply reply =
        asAlpha
            .header("Content-Type", "application/json")
            .send(method, path, rule(betaDestination));

    Replies.assertNotFound(reply, betaRule, path);
    assertThat(api.database().value("SELECT count(*) FROM alert_rules WHERE id = " + betaRule))
        .isEqualTo("1");
  }

  @Test
  void alertRuleAcceptsAnotherTenantsDestination() {
    Reply reply = asAlpha.post(alpha.project() + "/alert-rules", rule(betaDestination));

    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
  }

  @Test
  void alertRoutingRefusesAnotherTenantsDestination() {
    Reply reply =
        asAlpha.post(
            alpha.org() + "/me/alert-routing",
            "{\"projectId\":%d,\"destinationId\":%d,\"mode\":\"replace\"}"
                .formatted(alpha.projectId(), betaDestination));

    assertThat(reply.status()).isEqualTo(400);
    assertThat((String) reply.object().get("type")).endsWith("unknown-alert-destination");
    assertThat(reply.object().get("detail"))
        .isEqualTo("destination " + betaDestination + " not found in this organization");
  }

  @Test
  void issueCannotBeAssignedToAnOutsider() {
    Reply reply =
        asAlpha.patch(
            alpha.project() + "/issues/" + alpha.issueId() + "/assignee",
            "{\"userId\":\"" + beta.owner().id() + "\"}");

    assertThat(reply.status()).as(reply.body()).isEqualTo(400);
    assertThat((String) reply.object().get("type")).endsWith("invalid-assignee");
    assertThat(reply.object().get("detail"))
        .isEqualTo("Assignee is not a member of this organization. Invite them first.");
  }

  @TestFactory
  Stream<DynamicTest> nonNumericTenantIdIsReportedAsIdZero() {
    return Stream.of("/api/v1/projects/abc/issues", "/api/v1/orgs/abc/projects")
        .map(value -> dynamicTest(value, () -> nonNumericTenantIdIsReportedAsIdZero(value)));
  }

  private void nonNumericTenantIdIsReportedAsIdZero(String path) {
    Replies.assertNotFound(asAlpha.get(path), 0, path);
  }

  @Test
  void absentProjectIsAnsweredLikeAnotherTenantsProject() {
    String path = "/api/v1/projects/999999/issues";

    Replies.assertNotFound(asAlpha.get(path), 999999, path);
  }

  @Test
  void interleavedConcurrentRequestsNeverShowTheOtherTenantsRows()
      throws InterruptedException, ExecutionException {
    List<Callable<List<Object>>> requests = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      requests.add(() -> issueTitles(alpha));
      requests.add(() -> issueTitles(beta));
    }
    ExecutorService executor = Executors.newFixedThreadPool(8);
    try {
      List<Future<List<Object>>> answers = executor.invokeAll(requests, 60, TimeUnit.SECONDS);

      for (int i = 0; i < answers.size(); i++) {
        assertThat(answers.get(i).get()).containsExactly(i % 2 == 0 ? "alpha issue" : "beta issue");
      }
    } finally {
      executor.shutdownNow();
    }
  }

  @SuppressWarnings("unchecked")
  private static List<Object> issueTitles(Tenant tenant) {
    Reply reply = api.as(tenant.owner()).get(tenant.project() + "/issues");
    List<java.util.Map<String, Object>> rows =
        (List<java.util.Map<String, Object>>) reply.object().get("data");
    return rows.stream().map(row -> row.get("title")).toList();
  }

  private static long createdId(Reply reply) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    return ((java.math.BigDecimal) reply.object().get("id")).longValueExact();
  }

  private static String destination(String name) {
    return "{\"kind\":\"webhook\",\"name\":\""
        + name
        + "\",\"config\":{\"url\":\"http://hook.test/x\"}}";
  }

  private static String rule(long destinationId) {
    return "{\"name\":\"r\",\"conditions\":{},\"actions\":{\"destinationIds\":["
        + destinationId
        + "]}}";
  }
}

package org.arguslog.api.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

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

class ErrorBodyCharacterisationTest {

  private static ApiService api;
  private static Tenant tenant;
  private static Http owner;

  @BeforeAll
  static void start() {
    api = ApiService.start();
    tenant = Tenant.create(api, "alpha");
    owner = api.as(tenant.owner());
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @TestFactory
  Stream<DynamicTest> unreadableBodyGetsTheDefaultErrorBody() {
    return Stream.of("{", "", "null", "{\"version\":{}}")
        .map(
            value ->
                dynamicTest(
                    "body [" + value + "]", () -> unreadableBodyGetsTheDefaultErrorBody(value)));
  }

  private void unreadableBodyGetsTheDefaultErrorBody(String body) {
    String path = tenant.project() + "/releases";

    Replies.assertDefaultError(owner.post(path, body), 400, "Bad Request", path);
  }

  @Test
  void wrongContentTypeIsUnsupported() {
    String path = tenant.project() + "/releases";

    Reply reply = owner.header("Content-Type", "text/plain").send("POST", path, "x");

    Replies.assertDefaultError(reply, 415, "Unsupported Media Type", path);
    assertThat(reply.header("accept")).contains("application/json");
  }

  @Test
  void unacceptableResponseTypeGetsAnEmpty406() {
    Reply reply = owner.header("Accept", "application/xml").get("/api/v1/me");

    Replies.assertEmpty(reply, 406);
  }

  @Test
  void wrongMethodNamesTheAllowedOne() {
    Reply reply = owner.delete("/api/v1/me");

    Replies.assertDefaultError(reply, 405, "Method Not Allowed", "/api/v1/me");
    assertThat(reply.header("allow")).isEqualTo("GET");
  }

  @TestFactory
  Stream<DynamicTest> unknownPathGetsTheDefaultErrorBody() {
    return Stream.of("/api/v1/nope", "/api/v1/me/")
        .map(value -> dynamicTest(value, () -> unknownPathGetsTheDefaultErrorBody(value)));
  }

  private void unknownPathGetsTheDefaultErrorBody(String path) {
    Replies.assertDefaultError(owner.get(path), 404, "Not Found", path);
  }

  @TestFactory
  Stream<DynamicTest> nonNumericParameterIsABadRequest() {
    return Stream.of("/issues/abc", "/issues?limit=abc")
        .map(value -> dynamicTest(value, () -> nonNumericParameterIsABadRequest(value)));
  }

  private void nonNumericParameterIsABadRequest(String suffix) {
    String path = tenant.project() + suffix;

    Replies.assertDefaultError(owner.get(path), 400, "Bad Request", path.replaceFirst("\\?.*", ""));
  }

  @Test
  void malformedAlertRuleGetsItsOwnProblem() {
    String path = tenant.project() + "/alert-rules";

    Replies.assertProblem(
        owner.post(path, "{"),
        400,
        "invalid-alert-rule",
        "Malformed alert rule payload",
        "request body does not match the alert rule schema — see the OpenAPI spec for"
            + " AlertRuleRequest",
        path);
  }

  @TestFactory
  Stream<DynamicTest> validationFailureNamesTheRule() {
    return Stream.of(
            new String[] {
              "/api/v1/orgs",
              "{\"name\":\"x\"}",
              "invalid-org",
              "name must be at least 2 characters"
            },
            new String[] {
              "/api/v1/projects/{project}/releases", "{}", "invalid-release", "version is required"
            })
        .map(
            row ->
                dynamicTest(
                    String.join(" ", row),
                    () -> validationFailureNamesTheRule(row[0], row[1], row[2], row[3])));
  }

  private void validationFailureNamesTheRule(
      String template, String body, String slug, String detail) {
    String path = template.replace("{project}", Long.toString(tenant.projectId()));

    Reply reply = owner.post(path, body);

    assertThat(reply.status()).isEqualTo(400);
    assertThat(reply.contentType()).isEqualTo("application/problem+json");
    assertThat(reply.object())
        .containsOnlyKeys("type", "title", "status", "detail", "instance")
        .containsEntry("detail", detail)
        .containsEntry("instance", path);
    assertThat((String) reply.object().get("type")).endsWith(slug);
  }

  @TestFactory
  Stream<DynamicTest> missingEntityIsReportedAsNotFound() {
    return Stream.of("/issues/999999", "/releases/999999/issues")
        .map(value -> dynamicTest(value, () -> missingEntityIsReportedAsNotFound(value)));
  }

  private void missingEntityIsReportedAsNotFound(String suffix) {
    Reply reply = owner.get(tenant.project() + suffix);

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.contentType()).isEqualTo("application/problem+json");
    assertThat(reply.object()).containsOnlyKeys("type", "title", "status", "detail", "instance");
  }

  @Test
  void missingIssueIsDescribedAsAMissingProject() {
    String path = tenant.project() + "/issues/999999";

    Replies.assertNotFound(owner.get(path), 999999, path);
  }

  @Test
  void duplicateReleaseVersionConflicts() {
    Reply reply = owner.post(tenant.project() + "/releases", "{\"version\":\"alpha-1.0\"}");

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.contentType()).isEqualTo("application/problem+json");
    assertThat(reply.object()).containsOnlyKeys("type", "title", "status", "detail", "instance");
    assertThat((String) reply.object().get("type")).endsWith("duplicate-release");
  }

  @Test
  void duplicateDestinationNameConflicts() {
    String path = tenant.org() + "/alert-destinations";
    String body =
        "{\"name\":\"hook\",\"kind\":\"webhook\",\"config\":{\"url\":\"https://example.test/hook\"}}";
    assertThat(owner.post(path, body).status()).isEqualTo(201);

    Reply reply = owner.post(path, body);

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.object().get("detail"))
        .isEqualTo("A destination named 'hook' already exists in this organization.");
  }

  @Test
  void secondOrganisationOfARegularUserHitsTheCap() {
    Reply reply = owner.post("/api/v1/orgs", "{\"name\":\"second org\",\"slug\":\"second-org\"}");

    Replies.assertProblem(
        reply,
        402,
        "org-cap-exceeded",
        (String) reply.object().get("title"),
        "Your regular tier allows 1 organization per user. Upgrade an existing organization to"
            + " create another, or get invited to a teammate's workspace.",
        "/api/v1/orgs");
  }

  @Test
  void unknownFieldsAreIgnored() {
    Reply reply =
        owner.post(tenant.project() + "/releases", "{\"version\":\"9.9\",\"surprise\":true}");

    assertThat(reply.status()).isEqualTo(201);
    assertThat(reply.object()).containsOnlyKeys("id", "projectId", "version", "createdAt");
  }

  @Test
  void projectWithoutRepositoryCannotListBranches() {
    String path = tenant.org() + "/projects/" + tenant.projectId() + "/git/branches";

    Replies.assertProblem(
        owner.get(path),
        422,
        "git-repo-missing",
        "Git repository not configured",
        "This project has no Git repository configured. Set one in Project settings.",
        path);
  }

  @TestFactory
  Stream<DynamicTest> unknownPathBelowATenantIsAServerError() {
    return Stream.of("/api/v1/projects/{project}/nope", "/api/v1/orgs/{org}/nope")
        .map(value -> dynamicTest(value, () -> unknownPathBelowATenantIsAServerError(value)));
  }

  private void unknownPathBelowATenantIsAServerError(String template) {
    String path =
        template
            .replace("{project}", Long.toString(tenant.projectId()))
            .replace("{org}", Long.toString(tenant.orgId()));

    Replies.assertDefaultError(owner.get(path), 500, "Internal Server Error", path);
  }

  @Test
  void unconfiguredSlackCallbackAnswersPlainText() {
    Reply reply = api.anonymous().get("/api/v1/slack/oauth/callback");

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.contentType()).isEqualTo("text/plain;charset=UTF-8");
    assertThat(reply.body()).isEqualTo("Slack OAuth is not configured on this Arguslog instance.");
  }

  @Test
  void unreadableCursorIsRefused() {
    Reply reply = owner.get(tenant.project() + "/issues?cursor=!!!");

    assertThat(reply.status()).isEqualTo(400);
    assertThat((String) reply.object().get("type")).endsWith("invalid-cursor");
    assertThat(reply.object().get("detail")).isEqualTo("cursor is not valid base64url");
  }

  @Test
  void unconfiguredSlackInstallAnswersPlainTextLabelledAsJson() {
    Reply reply = owner.get(tenant.org() + "/integrations/slack/oauth/install");

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.contentType()).isEqualTo("application/json");
    assertThat(reply.body()).isEqualTo("Slack OAuth is not configured on this Arguslog instance.");
  }
}

package org.arguslog.api.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.util.Map;
import java.util.stream.Stream;
import org.arguslog.api.characterisation.support.ApiService;
import org.arguslog.api.characterisation.support.Database;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.RecordedJson;
import org.arguslog.api.characterisation.support.Reply;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestInstance;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RecordedBodiesCharacterisationTest {

  private static final String OWNER_ID = "11111111-1111-4111-8111-111111111111";
  private static final String MEMBER_ID = "22222222-2222-4222-8222-222222222222";
  private static final String ADMIN_ID = "33333333-3333-4333-8333-333333333333";

  private ApiService api;
  private Http owner;
  private Http admin;

  @BeforeAll
  void startServiceWithSeededData() {
    api = ApiService.start();
    seedRows(api.database());
    owner =
        api.anonymous()
            .bearer(
                api.issuer()
                    .token(java.util.UUID.fromString(OWNER_ID), "owner@example.test", "Owner One"));
    admin =
        api.anonymous()
            .bearer(
                api.issuer()
                    .token(java.util.UUID.fromString(ADMIN_ID), "admin@example.test", "Admin"));
    seedThroughApi();
  }

  @AfterAll
  void stopService() {
    api.close();
  }

  @TestFactory
  Stream<DynamicTest> memberReadEndpointReturnsTheRecordedBody() {
    return Stream.of(
            new String[] {"info", "/api/v1/info"},
            new String[] {"platforms", "/api/v1/platforms"},
            new String[] {"me", "/api/v1/me"},
            new String[] {"me-tokens", "/api/v1/me/tokens"},
            new String[] {"orgs", "/api/v1/orgs"},
            new String[] {"org-members", "/api/v1/orgs/1/members"},
            new String[] {"org-projects", "/api/v1/orgs/1/projects"},
            new String[] {"org-project", "/api/v1/orgs/1/projects/1"},
            new String[] {"project-keys", "/api/v1/projects/1/keys"},
            new String[] {
              "project-keys-with-revoked", "/api/v1/projects/1/keys?includeRevoked=true"
            },
            new String[] {"issues", "/api/v1/projects/1/issues"},
            new String[] {"issues-first-page", "/api/v1/projects/1/issues?limit=1"},
            new String[] {
              "issues-filtered", "/api/v1/projects/1/issues?status=resolved&level=warning&q=Second"
            },
            new String[] {"issue-full", "/api/v1/projects/1/issues/1"},
            new String[] {"issue-minimal", "/api/v1/projects/1/issues/2"},
            new String[] {"issue-events", "/api/v1/projects/1/issues/1/events"},
            new String[] {"releases", "/api/v1/projects/1/releases"},
            new String[] {"release", "/api/v1/projects/1/releases/1"},
            new String[] {"release-issues", "/api/v1/projects/1/releases/1/issues"},
            new String[] {"sourcemaps", "/api/v1/projects/1/releases/1/sourcemaps"},
            new String[] {"alert-destinations", "/api/v1/orgs/1/alert-destinations"},
            new String[] {"alert-destination", "/api/v1/orgs/1/alert-destinations/1"},
            new String[] {"alert-rules", "/api/v1/projects/1/alert-rules"},
            new String[] {"alert-rule", "/api/v1/projects/1/alert-rules/1"},
            new String[] {"alert-routing", "/api/v1/orgs/1/me/alert-routing"},
            new String[] {"slack-workspaces", "/api/v1/orgs/1/integrations/slack/workspaces"})
        .map(
            row ->
                dynamicTest(
                    String.join(" ", row),
                    () -> memberReadEndpointReturnsTheRecordedBody(row[0], row[1])));
  }

  private void memberReadEndpointReturnsTheRecordedBody(String name, String path) {
    assertRecorded(name, owner.get(path));
  }

  @TestFactory
  Stream<DynamicTest> platformAdminReadEndpointReturnsTheRecordedBody() {
    return Stream.of(
            new String[] {"admin-stats", "/api/v1/admin/stats"},
            new String[] {"admin-users", "/api/v1/admin/users"},
            new String[] {"admin-orgs", "/api/v1/admin/orgs"},
            new String[] {"admin-org", "/api/v1/admin/orgs/1"},
            new String[] {"admin-audit", "/api/v1/admin/audit"})
        .map(
            row ->
                dynamicTest(
                    String.join(" ", row),
                    () -> platformAdminReadEndpointReturnsTheRecordedBody(row[0], row[1])));
  }

  private void platformAdminReadEndpointReturnsTheRecordedBody(String name, String path) {
    assertRecorded(name, admin.get(path));
  }

  private static void assertRecorded(String name, Reply reply) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.contentType()).isEqualTo("application/json");
    RecordedJson.assertMatches(name, reply.json());
  }

  private void seedThroughApi() {
    created(owner.post("/api/v1/me/tokens", "{\"name\":\"all scopes\"}"));
    created(
        owner.post(
            "/api/v1/me/tokens",
            "{\"name\":\"scoped\",\"scopes\":[\"issues:read\"],\"expiresAt\":\"2099-01-01T00:00:00Z\"}"));
    created(
        owner.post(
            "/api/v1/orgs/1/alert-destinations",
            "{\"kind\":\"webhook\",\"name\":\"hook\",\"config\":{\"url\":\"http://hook.test/alerts\"}}"));
    created(
        owner.post(
            "/api/v1/projects/1/alert-rules",
            "{\"name\":\"errors\",\"conditions\":{\"level\":{\"in\":[\"error\",\"fatal\"]},\"occurrenceThreshold\":5},\"actions\":{\"destinationIds\":[1]},\"throttleSeconds\":600,\"enabled\":false}"));
    created(
        owner.post(
            "/api/v1/orgs/1/me/alert-routing",
            "{\"projectId\":1,\"destinationId\":1,\"mode\":\"replace\"}"));
    created(
        owner.post(
            "/api/v1/orgs/1/integrations/slack/workspaces",
            "{\"slackTeamId\":\"T0RECORD\",\"slackTeamName\":\"Recorded\",\"botToken\":\"xoxb-generated-for-test\"}"));
    Reply grant =
        admin.post(
            "/api/v1/admin/users/" + MEMBER_ID + "/grant",
            "{\"tier\":\"silver\",\"months\":1,\"reason\":\"characterisation\"}");
    assertThat(grant.status()).as(grant.body()).isEqualTo(204);
  }

  private static void created(Reply reply) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
  }

  private static void seedRows(Database db) {
    String at = "'2026-01-02T03:04:05.123456Z'";
    for (Map.Entry<String, String> user :
        Map.of(OWNER_ID, "owner", MEMBER_ID, "member", ADMIN_ID, "admin").entrySet()) {
      db.execute(
          "INSERT INTO users(id, email, display_name, created_at, last_seen_at) VALUES ('"
              + user.getKey()
              + "', '"
              + user.getValue()
              + "@example.test', '"
              + user.getValue()
              + "', "
              + at
              + ", "
              + at
              + ")");
    }
    db.execute(
        "INSERT INTO organizations(slug, name, created_at) VALUES ('recorded-org', 'Recorded org', "
            + at
            + ")");
    db.execute(
        "INSERT INTO org_members(org_id, user_id, role, added_at) VALUES (1, '"
            + OWNER_ID
            + "', 'owner', "
            + at
            + "), (1, '"
            + MEMBER_ID
            + "', 'member', '2026-01-03T00:00:00Z')");
    db.execute(
        "INSERT INTO projects(org_id, slug, name, platform, created_at) VALUES (1,"
            + " 'recorded-project', 'Recorded project', 'javascript', "
            + at
            + ")");
    db.execute(
        "INSERT INTO project_keys(project_id, dsn_public, active, created_at) VALUES (1,"
            + " 'recorded-public-key', true, "
            + at
            + ")");
    db.execute(
        "INSERT INTO project_keys(project_id, dsn_public, active, created_at, rotated_at) VALUES"
            + " (1, 'recorded-revoked-key', false, '2026-01-01T00:00:00Z',"
            + " '2026-01-02T00:00:00Z')");
    db.execute(
        "INSERT INTO releases(project_id, version, created_at, released_at, git_sha, git_ref,"
            + " deploy_stage, changelog) VALUES (1, '1.0.0', "
            + at
            + ", '2026-01-02T00:00:00Z', 'abc1234', 'main', 'production', 'first')");
    db.execute(
        "INSERT INTO releases(project_id, version, created_at) VALUES (1, '0.9.0',"
            + " '2026-01-01T00:00:00Z')");
    db.execute(
        "INSERT INTO issues(project_id, fingerprint, status, level, title, culprit, first_seen_at,"
            + " last_seen_at, occurrence_count, assignee_user_id, first_seen_release_id,"
            + " ai_analysis, ai_analysis_model, ai_analyzed_at) VALUES (1, 'fp-full', 'unresolved',"
            + " 'error', 'TypeError: first', 'render at app.js:1', "
            + at
            + ", '2026-01-05T00:00:00Z', 9007199254740993, '"
            + MEMBER_ID
            + "', 1, 'analysis text', 'model-x', '2026-01-06T00:00:00Z')");
    db.execute(
        "INSERT INTO issues(project_id, fingerprint, status, level, title, first_seen_at,"
            + " last_seen_at, occurrence_count) VALUES (1, 'fp-minimal', 'resolved', 'warning',"
            + " 'Second', "
            + at
            + ", '2026-01-04T00:00:00Z', 1)");
    db.execute(
        "INSERT INTO events(id, issue_id, project_id, received_at, payload) VALUES"
            + " ('44444444-4444-4444-8444-444444444444', 1, 1, now(),"
            + " '{\"message\":\"boom\",\"level\":\"error\",\"count\":3,\"ratio\":0.5,\"big\":12345678901234567890,\"flag\":false,\"nothing\":null,\"tags\":{\"env\":\"test\"},\"list\":[]}')");
    db.execute(
        "INSERT INTO source_map_artifacts(release_id, r2_key, original_path, sha256, size_bytes,"
            + " created_at) VALUES (1, 'key/app.js.map', 'app.js.map', '"
            + "a".repeat(64)
            + "', 2048, "
            + at
            + ")");
  }
}

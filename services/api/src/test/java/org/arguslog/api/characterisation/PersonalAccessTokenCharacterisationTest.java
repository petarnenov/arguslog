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

class PersonalAccessTokenCharacterisationTest {

  private static ApiService api;
  private static Tenant tenant;

  @BeforeAll
  static void start() {
    api = ApiService.start();
    tenant = Tenant.create(api, "alpha");
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @Test
  void validTokenActsAsItsOwnerWithoutProfileClaims() {
    Reply reply = token("me", null).get("/api/v1/me");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.object())
        .containsOnlyKeys("userId", "isPlatformAdmin", "tier")
        .containsEntry("userId", tenant.owner().id().toString());
  }

  @Test
  void unknownTokenIsAnsweredLikeNoCredential() {
    assertUnauthenticated(api.anonymous().bearer("arglog_pat_AAAAAAAA_" + "a".repeat(48)));
  }

  @Test
  void truncatedTokenIsAnsweredLikeNoCredential() {
    assertUnauthenticated(api.anonymous().bearer("arglog_pat_short"));
  }

  @Test
  void expiredTokenIsAnsweredLikeNoCredential() {
    Http pat = token("expiring", null);
    api.database()
        .execute(
            "UPDATE personal_access_tokens SET expires_at = now() - interval '1 hour' WHERE name ="
                + " 'expiring'");

    assertUnauthenticated(pat);
  }

  @Test
  void revokedTokenStopsWorkingAndCannotBeRevokedTwice() {
    Reply created = create("revoked", null);
    String path = "/api/v1/me/tokens/" + created.object().get("id");

    assertThat(api.as(tenant.owner()).delete(path).status()).isEqualTo(204);
    assertUnauthenticated(api.anonymous().bearer((String) created.object().get("token")));
    Replies.assertEmpty(api.as(tenant.owner()).delete(path), 404);
  }

  @TestFactory
  Stream<DynamicTest> tokenMissingTheWriteScopeIsForbidden() {
    return Stream.of(
            new String[] {"POST", "/projects/{project}/releases"},
            new String[] {"PATCH", "/projects/{project}/issues/{issue}"},
            new String[] {"POST", "/projects/{project}/keys"},
            new String[] {"POST", "/projects/{project}/alert-rules"},
            new String[] {"POST", "/projects/{project}/releases/{release}/sourcemaps"},
            new String[] {"PATCH", "/orgs/{org}"},
            new String[] {"POST", "/orgs/{org}/alert-destinations"},
            new String[] {"POST", "/orgs/{org}/projects"})
        .map(
            row ->
                dynamicTest(
                    String.join(" ", row),
                    () -> tokenMissingTheWriteScopeIsForbidden(row[0], row[1])));
  }

  private void tokenMissingTheWriteScopeIsForbidden(String method, String template) {
    String path =
        "/api/v1"
            + template
                .replace("{project}", Long.toString(tenant.projectId()))
                .replace("{issue}", Long.toString(tenant.issueId()))
                .replace("{release}", Long.toString(tenant.releaseId()))
                .replace("{org}", Long.toString(tenant.orgId()));
    Http pat = token("read only " + template + method, "issues:read");

    Reply reply = pat.header("Content-Type", "application/json").send(method, path, "{}");

    Replies.assertEmpty(reply, 403);
    assertThat(reply.header("www-authenticate")).isEqualTo("Bearer");
  }

  @Test
  void readEndpointsDoNotAskForAReadScope() {
    Http pat = token("unrelated scope", "issues:read");

    assertThat(pat.get(tenant.project() + "/releases").status()).isEqualTo(200);
    assertThat(pat.get(tenant.org() + "/projects").status()).isEqualTo(200);
  }

  @Test
  void tokenIsRefusedOnAdminPaths() {
    Replies.assertProblem(
        token("admin", null).get("/api/v1/admin/stats"),
        403,
        "admin-forbidden",
        "Forbidden",
        "Admin endpoints require an interactive login (JWT) — PAT auth not supported here.",
        "/api/v1/admin/stats");
  }

  @Test
  void tokenCannotCreateAnotherToken() {
    Reply reply = token("minting", null).post("/api/v1/me/tokens", "{\"name\":\"child\"}");

    Replies.assertEmpty(reply, 403);
  }

  @Test
  void tokenCannotRevokeATokenOfItsOwner() {
    Reply reply = token("revoking", null).delete("/api/v1/me/tokens/1");

    Replies.assertEmpty(reply, 403);
  }

  private static Reply create(String name, String scope) {
    String scopes = scope == null ? "" : ",\"scopes\":[\"" + scope + "\"]";
    Reply reply =
        api.as(tenant.owner())
            .post("/api/v1/me/tokens", "{\"name\":\"" + name + "\"" + scopes + "}");
    assertThat(reply.status()).as(reply.body()).isEqualTo(201);
    return reply;
  }

  private static Http token(String name, String scope) {
    return api.anonymous().bearer((String) create(name, scope).object().get("token"));
  }

  private static void assertUnauthenticated(Http caller) {
    Reply reply = caller.get("/api/v1/me");

    Replies.assertEmpty(reply, 401);
    assertThat(reply.header("www-authenticate")).isEqualTo("Bearer");
  }
}

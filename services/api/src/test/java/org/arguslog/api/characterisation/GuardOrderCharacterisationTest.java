package org.arguslog.api.characterisation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import org.arguslog.api.characterisation.support.ApiService;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.characterisation.support.Tenant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Which answer wins when several checks would fail. The observed order is: authentication, user
 * sync, project or org access, rate limit, then PAT scope, admin check and request body.
 */
class GuardOrderCharacterisationTest {

  private static final int DEFAULT_TOKENS = 3;
  private static final int STRICT_TOKENS = 2;

  private static ApiService api;
  private static Tenant other;

  @BeforeAll
  static void start() {
    api =
        ApiService.start(
            Map.of(
                "RATELIMIT_DEFAULT_TOKENS",
                Integer.toString(DEFAULT_TOKENS),
                "RATELIMIT_DEFAULT_WINDOW",
                "PT10H",
                "RATELIMIT_STRICT_TOKENS",
                Integer.toString(STRICT_TOKENS),
                "RATELIMIT_STRICT_WINDOW",
                "PT10H"));
    other = Tenant.create(api, "other");
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @Test
  void defaultTierCountsDownAndThenAnswers429() {
    Http caller = api.as(api.person("counting"));

    for (int left = DEFAULT_TOKENS - 1; left >= 0; left--) {
      assertThat(caller.get("/api/v1/me").header("x-ratelimit-remaining"))
          .isEqualTo(Integer.toString(left));
    }

    assertRateLimited(caller.get("/api/v1/me"));
  }

  @Test
  void eachUserHasItsOwnBucket() {
    exhaust(api.as(api.person("greedy")));

    assertThat(api.as(api.person("patient")).get("/api/v1/me").status()).isEqualTo(200);
  }

  @Test
  void strictTierLimitsWebhookPathsPerForwardedAddressBeforeTheMissingHandlerShows() {
    Http caller = api.anonymous().header("X-Forwarded-For", "203.0.113.7, 10.0.0.1");

    for (int left = STRICT_TOKENS - 1; left >= 0; left--) {
      Reply reply = caller.post("/api/v1/webhooks/stripe", "{}");
      Replies.assertEmpty(reply, 401);
      assertThat(reply.header("x-ratelimit-remaining")).isEqualTo(Integer.toString(left));
    }

    assertRateLimited(caller.post("/api/v1/webhooks/stripe", "{}"));
    Reply neighbour =
        api.anonymous()
            .header("X-Forwarded-For", "203.0.113.8")
            .post("/api/v1/webhooks/stripe", "{}");
    assertThat(neighbour.status()).isEqualTo(401);
  }

  @Test
  void authenticationWinsOverProjectAccess() {
    Replies.assertEmpty(api.anonymous().get(other.project() + "/issues"), 401);
  }

  @Test
  void userIsSyncedBeforeProjectAccessRefuses() {
    Person newcomer = new Person(java.util.UUID.randomUUID(), "newcomer@example.test", "newcomer");

    Reply reply = api.as(newcomer).get(other.project() + "/issues");

    assertThat(reply.status()).isEqualTo(404);
    assertThat(
            api.database().value("SELECT count(*) FROM users WHERE id = '" + newcomer.id() + "'"))
        .hasToString("1");
  }

  @Test
  void userIsSyncedBeforeTheRateLimitRefuses() {
    Person person = api.person("synced");
    Http caller = api.as(person);
    exhaust(caller);
    String where = " WHERE id = '" + person.id() + "'";
    api.database().execute("UPDATE users SET last_seen_at = '2000-01-01Z'" + where);

    assertRateLimited(caller.get("/api/v1/me"));

    assertThat(api.database().value("SELECT last_seen_at > '2001-01-01Z' FROM users" + where))
        .isEqualTo("t");
  }

  @Test
  void projectAccessWinsOverRateLimitAndSpendsNoToken() {
    Http caller = api.as(api.person("outsider"));
    exhaust(caller);

    Reply reply = caller.get(other.project() + "/issues");

    Replies.assertNotFound(reply, other.projectId(), other.project() + "/issues");
    assertThat(reply.header("x-ratelimit-remaining")).isNull();
  }

  @Test
  void orgAccessWinsOverRateLimitAndSpendsNoToken() {
    Http caller = api.as(api.person("stranger"));
    exhaust(caller);

    Reply reply = caller.get(other.org() + "/projects");

    Replies.assertNotFound(reply, other.orgId(), other.org() + "/projects");
    assertThat(reply.header("x-ratelimit-remaining")).isNull();
  }

  @Test
  void rateLimitWinsOverTheUnreadableRequestBody() {
    Http caller = api.as(api.person("garbled"));
    exhaust(caller);

    assertRateLimited(caller.post("/api/v1/orgs", "{"));
  }

  @Test
  void rateLimitWinsOverTheAdminCheck() {
    Http caller = api.as(api.person("curious"));
    exhaust(caller);

    assertRateLimited(caller.get("/api/v1/admin/stats"));
  }

  @Test
  void tokenSharesItsOwnersBucketAndIsLimitedBeforeItsScopeIsChecked() {
    Tenant own = Tenant.create(api, "owner");
    Http owner = api.as(own.owner());
    Reply created =
        owner.post("/api/v1/me/tokens", "{\"name\":\"ci\",\"scopes\":[\"issues:read\"]}");
    Http pat = api.anonymous().bearer((String) created.object().get("token"));
    exhaust(owner);

    assertRateLimited(pat.get("/api/v1/me"));
    assertRateLimited(pat.post(own.project() + "/releases", "{}"));
  }

  private static void exhaust(Http caller) {
    for (int i = 0; i <= DEFAULT_TOKENS; i++) {
      caller.get("/api/v1/me");
    }
  }

  private static void assertRateLimited(Reply reply) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(429);
    assertThat(reply.contentType()).isEqualTo("application/problem+json;charset=ISO-8859-1");
    assertThat(reply.header("x-ratelimit-remaining")).isEqualTo("0");
    String retryAfter = reply.header("retry-after");
    assertThat(Long.parseLong(retryAfter)).isPositive().isLessThanOrEqualTo(36_000);
    assertThat(reply.json())
        .isEqualTo(
            Map.of(
                "title",
                "Rate limit exceeded",
                "status",
                BigDecimal.valueOf(429),
                "retryAfterSeconds",
                new BigDecimal(retryAfter)));
  }
}

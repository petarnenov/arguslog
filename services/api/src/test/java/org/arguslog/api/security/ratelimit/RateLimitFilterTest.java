package org.arguslog.api.security.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class RateLimitFilterTest {

  private static final int CAPACITY = 5;
  private static final String OWN_ROUTE = "/api/v1/me/tokens";
  private static final String PUBLIC_ROUTE = "/api/v1/info";

  private static ApiWebServer api;

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(Map.of("RATELIMIT_DEFAULT_TOKENS", String.valueOf(CAPACITY)));
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @Test
  void firstRequestPassesAndSetsRemainingHeader() {
    Reply reply = api.as(ApiWebServer.person("first")).get(OWN_ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.header("x-ratelimit-remaining")).isEqualTo("4");
  }

  @Test
  void exhaustedBucketReturns429WithRetryAfter() {
    Http caller = api.as(ApiWebServer.person("exhausted"));
    exhaust(caller);

    Reply reply = caller.get(OWN_ROUTE);

    assertThat(reply.status()).isEqualTo(429);
    assertThat(Integer.parseInt(reply.header("retry-after"))).isPositive();
    assertThat(reply.contentType()).startsWith("application/problem+json");
  }

  @Test
  void authenticatedRequestsKeyOnTheSubjectNotTheAddress() {
    Person person = ApiWebServer.person("roaming");
    exhaust(api.as(person).header("X-Forwarded-For", "1.1.1.1"));

    Reply reply = api.as(person).header("X-Forwarded-For", "2.2.2.2").get(OWN_ROUTE);

    assertThat(reply.status()).isEqualTo(429);
  }

  @Test
  void xForwardedForPicksFirstHopWhenAnonymous() {
    Http viaFirstProxy = api.anonymous().header("X-Forwarded-For", "3.3.3.3, 10.0.0.1");
    for (int request = 0; request < CAPACITY; request++) {
      assertThat(viaFirstProxy.get(PUBLIC_ROUTE).status()).isEqualTo(200);
    }

    assertThat(
            api.anonymous()
                .header("X-Forwarded-For", "3.3.3.3, 10.0.0.5")
                .get(PUBLIC_ROUTE)
                .status())
        .isEqualTo(429);
    assertThat(
            api.anonymous()
                .header("X-Forwarded-For", "4.4.4.4, 10.0.0.1")
                .get(PUBLIC_ROUTE)
                .status())
        .isEqualTo(200);
  }

  @Test
  void aRefusedNonMemberSpendsNoToken() {
    Person outsider = ApiWebServer.person("outsider");
    api.ownProject(7, 1);
    for (int request = 0; request <= CAPACITY; request++) {
      assertThat(api.as(outsider).get("/api/v1/projects/7/releases").status()).isEqualTo(404);
      assertThat(api.as(outsider).get("/api/v1/orgs/1/members").status()).isEqualTo(404);
    }

    Reply reply = api.as(outsider).get(OWN_ROUTE);

    assertThat(reply.header("x-ratelimit-remaining")).isEqualTo("4");
  }

  @Test
  void aTokenSharesItsOwnersBucket() {
    Person owner = ApiWebServer.person("shared");
    exhaust(api.as(owner));

    assertThat(api.asToken(owner.id()).get(OWN_ROUTE).status()).isEqualTo(429);
    assertThat(api.asToken(UUID.randomUUID()).get(OWN_ROUTE).status()).isEqualTo(200);
  }

  @Test
  void canBeSwitchedOff() {
    try (ApiWebServer unlimited =
        ApiWebServer.start(Map.of("RATELIMIT_ENABLED", "false", "RATELIMIT_DEFAULT_TOKENS", "1"))) {
      Http caller = unlimited.as(ApiWebServer.person("unlimited"));
      caller.get(OWN_ROUTE);

      Reply reply = caller.get(OWN_ROUTE);

      assertThat(reply.status()).isEqualTo(200);
      assertThat(reply.header("x-ratelimit-remaining")).isNull();
    }
  }

  private static void exhaust(Http caller) {
    for (int request = 0; request < CAPACITY; request++) {
      assertThat(caller.get(OWN_ROUTE).status()).isEqualTo(200);
    }
  }
}

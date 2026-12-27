package org.arguslog.api.adapter.in.web.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.arguslog.api.application.port.UserRepository;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UserSyncFilterTest {

  private static final String ROUTE = "/api/v1/me/tokens";

  private static ApiWebServer api;
  private static UserRepository users;

  private final Person person = ApiWebServer.person("synced");

  @BeforeAll
  static void start() {
    api = ApiWebServer.start();
    users = api.mock(UserRepository.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
  }

  @Test
  void upsertsFromJwtClaimsOnEveryRequest() {
    api.as(person).get(ROUTE);
    api.as(person).get(ROUTE);

    verify(users, org.mockito.Mockito.times(2))
        .upsertFromJwt(person.id(), person.email(), person.name());
  }

  @Test
  void fallsBackToPreferredUsernameWhenNameIsBlank() {
    get(
        claims -> {
          claims.put("name", "  ");
          claims.put("preferred_username", "handle");
        });

    verify(users).upsertFromJwt(person.id(), person.email(), "handle");
  }

  @Test
  void fallsBackToEmailLocalPartWhenNoNameAndNoPreferredUsername() {
    get(claims -> claims.put("email", "magic_link@example.test"));

    verify(users).upsertFromJwt(person.id(), "magic_link@example.test", "magic_link");
  }

  @Test
  void fallsBackToWholeEmailWhenLocalPartIsEmpty() {
    get(claims -> claims.put("email", "@weird.example"));

    verify(users).upsertFromJwt(person.id(), "@weird.example", "@weird.example");
  }

  @Test
  void skipsWhenEmailClaimIsMissing() {
    Reply reply = get(claims -> claims.remove("email"));

    assertThat(reply.status()).isEqualTo(200);
    verifyNoInteractions(users);
  }

  @Test
  void skipsWhenEmailClaimIsBlank() {
    get(claims -> claims.put("email", " "));

    verifyNoInteractions(users);
  }

  @Test
  void skipsWhenAuthIsNotJwt() {
    Reply reply = api.asToken(UUID.randomUUID()).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    verifyNoInteractions(users);
  }

  @Test
  void skipsWhenNoAuthIsPresent() {
    assertThat(api.anonymous().get("/api/v1/info").status()).isEqualTo(200);

    verifyNoInteractions(users);
  }

  @Test
  void skipsARequestTheRouteRefuses() {
    Reply reply = api.as(person).send("PATCH", ROUTE, null);

    assertThat(reply.status()).isEqualTo(405);
    verifyNoInteractions(users);
  }

  @Test
  void allowsRequestEvenWhenUpsertThrows() {
    doThrow(new IllegalStateException("database is down"))
        .when(users)
        .upsertFromJwt(any(), any(), any());

    assertThat(api.as(person).get(ROUTE).status()).isEqualTo(200);
    verify(users).upsertFromJwt(person.id(), person.email(), person.name());
  }

  private Reply get(Consumer<Map<String, Object>> change) {
    Map<String, Object> claims =
        api.issuer().claims(person.id(), person.email(), Instant.now().plusSeconds(600));
    change.accept(claims);
    return api.anonymous().bearer(api.issuer().sign(claims)).get(ROUTE);
  }
}

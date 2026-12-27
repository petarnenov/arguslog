package org.arguslog.api.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.arguslog.api.admin.application.port.AdminQueryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class AdminGrantServiceTest {

  private static final UUID TARGET = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final UUID ADMIN = UUID.fromString("33333333-3333-3333-3333-333333333333");
  private static final String ADMIN_EMAIL = "admin@example.test";

  @Mock AdminQueryPort port;

  private final JsonMapper json = JsonMapper.shared();
  private AdminGrantService service;

  @BeforeEach
  void setUp() {
    service = new AdminGrantService(port, json);
  }

  @Test
  void aTimedGrantExpiresAfterThirtyDaysPerMonthAndIsAudited() {
    Instant before = Instant.now();

    service.grantToUser(TARGET, " Gold ", 3, "promo", ADMIN, ADMIN_EMAIL);

    ArgumentCaptor<Instant> until = ArgumentCaptor.forClass(Instant.class);
    verify(port).recordUserGrant(eq(TARGET), eq("gold"), until.capture(), eq(ADMIN), eq("promo"));
    assertThat(until.getValue())
        .isBetween(before.plus(Duration.ofDays(90)), Instant.now().plus(Duration.ofDays(90)));
    JsonNode payload = auditPayload("grant_tier");
    assertThat(payload.path("tier").asString()).isEqualTo("gold");
    assertThat(payload.path("months").asInt()).isEqualTo(3);
    assertThat(payload.path("until").asString()).isEqualTo(until.getValue().toString());
    assertThat(payload.path("reason").asString()).isEqualTo("promo");
  }

  @Test
  void aPermanentGrantHasNoExpiry() {
    service.grantToUser(TARGET, "silver", 0, null, ADMIN, ADMIN_EMAIL);

    verify(port).recordUserGrant(eq(TARGET), eq("silver"), isNull(), eq(ADMIN), isNull());
    JsonNode payload = auditPayload("grant_tier");
    assertThat(payload.path("until").asString()).isEmpty();
    assertThat(payload.path("reason").asString()).isEmpty();
  }

  @Test
  void invalidGrantsWriteNothing() {
    assertRejected(null, 1, "tier is required");
    assertRejected("diamond", 1, "Unknown tier");
    assertRejected("regular", 1, "elevated tiers");
    assertRejected("gold", 2, "months must be");
    verifyNoInteractions(port);
  }

  @Test
  void aRevokeIsRecordedAndAudited() {
    service.revokeUser(TARGET, ADMIN, ADMIN_EMAIL);

    verify(port).revokeUserGrant(TARGET);
    assertThat(auditPayload("revoke_tier").isEmpty()).isTrue();
  }

  private void assertRejected(String tier, int months, String message) {
    assertThatThrownBy(() -> service.grantToUser(TARGET, tier, months, null, ADMIN, ADMIN_EMAIL))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining(message);
  }

  private JsonNode auditPayload(String action) {
    ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
    verify(port)
        .writeAudit(
            eq(ADMIN),
            eq(ADMIN_EMAIL),
            eq(action),
            eq("user"),
            eq(TARGET.toString()),
            payload.capture());
    return json.readTree(payload.getValue());
  }
}

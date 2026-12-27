package org.arguslog.worker.alert.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.worker.alert.application.port.AlertContextResolver;
import org.arguslog.worker.alert.application.port.AlertContextResolver.Resolved;
import org.arguslog.worker.alert.application.port.AlertDestinationRepository;
import org.arguslog.worker.alert.application.port.AlertDispatcher;
import org.arguslog.worker.alert.application.port.UserAlertRoutingLookup;
import org.arguslog.worker.alert.application.port.UserAlertRoutingLookup.OverrideRow;
import org.arguslog.worker.alert.domain.Alert;
import org.arguslog.worker.alert.domain.AlertDestination;
import org.arguslog.worker.alert.domain.AlertDestination.Kind;
import org.arguslog.worker.alert.domain.AlertRule;
import org.arguslog.worker.event.domain.PersistedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class DispatchAlertServiceTest {

  @Mock AlertDestinationRepository destinations;
  @Mock AlertContextResolver resolver;
  @Mock UserAlertRoutingLookup userRouting;

  private final ObjectMapper mapper = new ObjectMapper();

  private final PersistedEvent event =
      new PersistedEvent(
          7L,
          101L,
          "error",
          true,
          3L,
          Instant.parse("2026-05-05T11:59:00Z"),
          Instant.parse("2026-05-05T12:00:00Z"));

  // No assignee → per-user override path stays cold.
  private final Resolved ctx = new Resolved(1L, "acme", "web", "TypeError: x", null);

  private final RecordingDispatcher telegram = new RecordingDispatcher(Kind.TELEGRAM);
  private final RecordingDispatcher slack = new RecordingDispatcher(Kind.SLACK);

  DispatchAlertService service;

  @BeforeEach
  void setUp() {
    service =
        new DispatchAlertService(destinations, resolver, userRouting, List.of(telegram, slack));
  }

  @Test
  void noDestinationsInActionsShortCircuits() throws Exception {
    int sent = service.dispatch(rule(1, "{}"), event);
    assertThat(sent).isZero();
    verify(destinations, never()).findAllById(any());
    verify(resolver, never()).resolve(any());
  }

  @Test
  void unresolvableContextSkipsDispatch() throws Exception {
    when(resolver.resolve(event)).thenReturn(Optional.empty());
    int sent = service.dispatch(rule(1, "{\"destinationIds\":[10]}"), event);
    assertThat(sent).isZero();
    verify(destinations, never()).findAllById(any());
  }

  @Test
  void deletedDestinationsAreSkippedSilently() throws Exception {
    when(resolver.resolve(event)).thenReturn(Optional.of(ctx));
    when(destinations.findAllById(List.of(10L, 20L))).thenReturn(List.of());
    int sent = service.dispatch(rule(1, "{\"destinationIds\":[10,20]}"), event);
    assertThat(sent).isZero();
    assertThat(telegram.calls).isEmpty();
  }

  @Test
  void routesEachDestinationToItsKindDispatcher() throws Exception {
    AlertDestination tg = new AlertDestination(10L, 1L, Kind.TELEGRAM, "ops", "{}");
    AlertDestination sl = new AlertDestination(20L, 1L, Kind.SLACK, "alerts", "{}");
    when(resolver.resolve(event)).thenReturn(Optional.of(ctx));
    when(destinations.findAllById(List.of(10L, 20L))).thenReturn(List.of(tg, sl));

    int sent = service.dispatch(rule(1, "{\"destinationIds\":[10,20]}"), event);

    assertThat(sent).isEqualTo(2);
    assertThat(telegram.calls).hasSize(1);
    assertThat(slack.calls).hasSize(1);

    Alert delivered = telegram.calls.get(0);
    assertThat(delivered.ruleId()).isEqualTo(1L);
    assertThat(delivered.orgSlug()).isEqualTo("acme");
    assertThat(delivered.projectSlug()).isEqualTo("web");
    assertThat(delivered.issueTitle()).isEqualTo("TypeError: x");
    assertThat(delivered.occurrenceCount()).isEqualTo(3L);
  }

  @Test
  void destinationKindWithoutDispatcherIsSkipped() throws Exception {
    AlertDestination email = new AlertDestination(30L, 1L, Kind.EMAIL, "ops@", "{}");
    when(resolver.resolve(event)).thenReturn(Optional.of(ctx));
    when(destinations.findAllById(List.of(30L))).thenReturn(List.of(email));

    int sent = service.dispatch(rule(1, "{\"destinationIds\":[30]}"), event);

    assertThat(sent).isZero();
    assertThat(telegram.calls).isEmpty();
    assertThat(slack.calls).isEmpty();
  }

  @Test
  void crashingDispatcherDoesNotPoisonTheRestOfFanOut() throws Exception {
    AlertDispatcher crashy =
        new AlertDispatcher() {
          @Override
          public Kind kind() {
            return Kind.WEBHOOK;
          }

          @Override
          public void dispatch(Alert alert, AlertDestination destination) {
            throw new RuntimeException("boom");
          }
        };
    DispatchAlertService svc =
        new DispatchAlertService(destinations, resolver, userRouting, List.of(crashy, telegram));
    AlertDestination wb = new AlertDestination(40L, 1L, Kind.WEBHOOK, "wh", "{}");
    AlertDestination tg = new AlertDestination(10L, 1L, Kind.TELEGRAM, "ops", "{}");
    when(resolver.resolve(event)).thenReturn(Optional.of(ctx));
    when(destinations.findAllById(List.of(40L, 10L))).thenReturn(List.of(wb, tg));

    int sent = svc.dispatch(rule(1, "{\"destinationIds\":[40,10]}"), event);

    assertThat(sent).isEqualTo(2);
    assertThat(telegram.calls).hasSize(1); // telegram still ran after webhook crashed
  }

  @Test
  void registeringTwoDispatchersForSameKindFailsFast() {
    AlertDispatcher dup = new RecordingDispatcher(Kind.TELEGRAM);
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                new DispatchAlertService(
                    destinations, resolver, userRouting, List.of(telegram, dup)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void assigneeOverridesAreAppendedAndDeduped() throws Exception {
    UUID assignee = UUID.fromString("11111111-1111-1111-1111-111111111111");
    Resolved withAssignee = new Resolved(1L, "acme", "web", "TypeError: x", assignee);
    AlertDestination tg = new AlertDestination(10L, 1L, Kind.TELEGRAM, "ops", "{}");
    AlertDestination sl = new AlertDestination(99L, 1L, Kind.SLACK, "dm-petar", "{}");

    when(resolver.resolve(event)).thenReturn(Optional.of(withAssignee));
    // Override list includes a duplicate (10, already on the rule) plus a new id (99). After merge
    // we expect [10, 99] — duplicate dropped, override id appended after rule defaults.
    when(userRouting.findOverridesForAssignee(1L, assignee, 101L))
        .thenReturn(
            List.of(
                new OverrideRow(10L, UserAlertRoutingLookup.Mode.ADDITIVE),
                new OverrideRow(99L, UserAlertRoutingLookup.Mode.ADDITIVE)));
    when(destinations.findAllById(List.of(10L, 99L))).thenReturn(List.of(tg, sl));

    int sent = service.dispatch(rule(1, "{\"destinationIds\":[10]}"), event);

    assertThat(sent).isEqualTo(2);
    verify(destinations).findAllById(List.of(10L, 99L));
    assertThat(telegram.calls).hasSize(1);
    assertThat(slack.calls).hasSize(1);
  }

  @Test
  void unassignedIssueSkipsOverrideLookup() throws Exception {
    AlertDestination tg = new AlertDestination(10L, 1L, Kind.TELEGRAM, "ops", "{}");
    when(resolver.resolve(event)).thenReturn(Optional.of(ctx)); // ctx has null assignee
    when(destinations.findAllById(List.of(10L))).thenReturn(List.of(tg));

    service.dispatch(rule(1, "{\"destinationIds\":[10]}"), event);

    verify(userRouting, never()).findOverridesForAssignee(anyLong(), any(), anyLong());
  }

  @Test
  void replaceModeDropsRuleDefaultsForAssignee() throws Exception {
    UUID assignee = UUID.fromString("33333333-3333-3333-3333-333333333333");
    Resolved withAssignee = new Resolved(1L, "acme", "web", "TypeError: x", assignee);
    AlertDestination dm = new AlertDestination(77L, 1L, Kind.SLACK, "dm-petar", "{}");

    when(resolver.resolve(event)).thenReturn(Optional.of(withAssignee));
    // A single replace-mode override drops the rule's default destination (10) and the assignee
    // only sees 77 — the team channel still works for everyone else because rule 10 wasn't
    // touched at the rule level.
    when(userRouting.findOverridesForAssignee(1L, assignee, 101L))
        .thenReturn(List.of(new OverrideRow(77L, UserAlertRoutingLookup.Mode.REPLACE)));
    when(destinations.findAllById(List.of(77L))).thenReturn(List.of(dm));

    int sent = service.dispatch(rule(1, "{\"destinationIds\":[10]}"), event);

    assertThat(sent).isEqualTo(1);
    verify(destinations).findAllById(List.of(77L));
    assertThat(slack.calls).hasSize(1);
    assertThat(telegram.calls).isEmpty();
  }

  @Test
  void overrideLookupFailureFallsBackToRuleDefaults() throws Exception {
    UUID assignee = UUID.fromString("22222222-2222-2222-2222-222222222222");
    Resolved withAssignee = new Resolved(1L, "acme", "web", "TypeError: x", assignee);
    AlertDestination tg = new AlertDestination(10L, 1L, Kind.TELEGRAM, "ops", "{}");

    when(resolver.resolve(event)).thenReturn(Optional.of(withAssignee));
    when(userRouting.findOverridesForAssignee(1L, assignee, 101L))
        .thenThrow(new RuntimeException("db blip"));
    when(destinations.findAllById(List.of(10L))).thenReturn(List.of(tg));

    int sent = service.dispatch(rule(1, "{\"destinationIds\":[10]}"), event);

    assertThat(sent).isEqualTo(1);
    assertThat(telegram.calls).hasSize(1);
  }

  @Test
  void preservesDestinationOrderFromActions() throws Exception {
    AlertDestination first = new AlertDestination(20L, 1L, Kind.TELEGRAM, "second-id-first", "{}");
    AlertDestination second = new AlertDestination(10L, 1L, Kind.TELEGRAM, "first-id-second", "{}");
    when(resolver.resolve(event)).thenReturn(Optional.of(ctx));
    when(destinations.findAllById(List.of(20L, 10L))).thenReturn(List.of(first, second));

    service.dispatch(rule(1, "{\"destinationIds\":[20,10]}"), event);

    verify(destinations).findAllById(List.of(20L, 10L));
    assertThat(telegram.calls).extracting(Alert::ruleId).containsExactly(1L, 1L);
  }

  private AlertRule rule(long id, String actionsJson) throws Exception {
    JsonNode actions = mapper.readTree(actionsJson);
    return new AlertRule(id, 101L, "rule-" + id, mapper.readTree("{}"), actions, 300);
  }

  private static class RecordingDispatcher implements AlertDispatcher {
    final Kind kind;
    final java.util.List<Alert> calls = new java.util.ArrayList<>();

    RecordingDispatcher(Kind kind) {
      this.kind = kind;
    }

    @Override
    public Kind kind() {
      return kind;
    }

    @Override
    public void dispatch(Alert alert, AlertDestination destination) {
      calls.add(alert);
    }
  }
}

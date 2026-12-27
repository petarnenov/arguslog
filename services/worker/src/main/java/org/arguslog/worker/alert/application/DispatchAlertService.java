package org.arguslog.worker.alert.application;

import jakarta.inject.Singleton;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.arguslog.worker.alert.application.port.AlertContextResolver;
import org.arguslog.worker.alert.application.port.AlertContextResolver.Resolved;
import org.arguslog.worker.alert.application.port.AlertDestinationRepository;
import org.arguslog.worker.alert.application.port.AlertDispatcher;
import org.arguslog.worker.alert.application.port.UserAlertRoutingLookup;
import org.arguslog.worker.alert.application.port.UserAlertRoutingLookup.OverrideRow;
import org.arguslog.worker.alert.domain.Alert;
import org.arguslog.worker.alert.domain.AlertDestination;
import org.arguslog.worker.alert.domain.AlertRule;
import org.arguslog.worker.event.domain.PersistedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * Picks the right {@link AlertDispatcher} for each destination on a fired rule. Per-dispatcher
 * failures are isolated: a broken Telegram dispatch never drops a Slack one in the same fan-out.
 *
 * <p>If the issue has an assignee, the rule's default destination set is augmented with that user's
 * per-user routing overrides (V42 / V43 — {@code user_alert_routing_overrides}). Per-row {@code
 * mode} controls behaviour: {@code additive} appends override destinations to the team defaults
 * (the team channel still fires); {@code replace} drops the rule defaults entirely so the assignee
 * gets only their personal destinations. Replace wins if any override row for this assignee is in
 * replace mode — the assignee opted in explicitly, so respect it.
 */
@Singleton
public class DispatchAlertService implements DispatchAlertUseCase {

  private static final Logger log = LoggerFactory.getLogger(DispatchAlertService.class);

  private final AlertDestinationRepository destinations;
  private final AlertContextResolver context;
  private final UserAlertRoutingLookup userRouting;
  private final Map<AlertDestination.Kind, AlertDispatcher> dispatchers;

  public DispatchAlertService(
      AlertDestinationRepository destinations,
      AlertContextResolver context,
      UserAlertRoutingLookup userRouting,
      List<AlertDispatcher> dispatchers) {
    this.destinations = destinations;
    this.context = context;
    this.userRouting = userRouting;
    this.dispatchers = new EnumMap<>(AlertDestination.Kind.class);
    for (AlertDispatcher d : dispatchers) {
      AlertDispatcher prior = this.dispatchers.put(d.kind(), d);
      if (prior != null) {
        throw new IllegalStateException(
            "two dispatchers registered for " + d.kind() + ": " + prior + " and " + d);
      }
    }
  }

  @Override
  public int dispatch(AlertRule rule, PersistedEvent event) {
    List<Long> ruleDestinationIds = readDestinationIds(rule.actions());
    if (ruleDestinationIds.isEmpty()) {
      log.debug("rule {} has no destinations; nothing to dispatch", rule.id());
      return 0;
    }

    Optional<Resolved> ctx = context.resolve(event);
    if (ctx.isEmpty()) {
      log.warn(
          "skip dispatch for rule {} — could not resolve project/issue context for issue {}",
          rule.id(),
          event.issueId());
      return 0;
    }

    List<Long> destinationIds = mergeWithUserOverrides(ruleDestinationIds, ctx.get(), event);
    List<AlertDestination> resolved = destinations.findAllById(destinationIds);
    if (resolved.isEmpty()) {
      log.warn(
          "rule {} pointed at destinations {} but none resolved (deleted? wrong org?)",
          rule.id(),
          destinationIds);
      return 0;
    }

    Alert alert = buildAlert(rule, event, ctx.get());
    int attempted = 0;
    for (AlertDestination destination : resolved) {
      AlertDispatcher dispatcher = dispatchers.get(destination.kind());
      if (dispatcher == null) {
        log.warn(
            "no dispatcher for kind {} (destination {}); skipping",
            destination.kind(),
            destination.id());
        continue;
      }
      attempted++;
      try {
        dispatcher.dispatch(alert, destination);
      } catch (RuntimeException e) {
        // Defense in depth: dispatchers are supposed to swallow their own failures, but a bug
        // there shouldn't poison the rest of the fan-out for the same alert.
        log.warn(
            "dispatcher {} threw for destination {} ({}): {}",
            dispatcher.getClass().getSimpleName(),
            destination.id(),
            destination.kind(),
            e.getMessage());
      }
    }
    return attempted;
  }

  /**
   * Returns rule destinations + (when an assignee is on the issue) that user's routing-override
   * destinations. Order: rule defaults first, then override ids appended; a {@link LinkedHashSet}
   * de-dupes so a destination on both lists is dispatched once. If any override row is in {@code
   * replace} mode, the rule defaults are dropped and only override ids fire — this gives the
   * assignee an explicit "no team channel ping" escape hatch. If the per-user lookup throws (DB
   * blip), the rule's defaults still go out.
   */
  private List<Long> mergeWithUserOverrides(
      List<Long> ruleDestinationIds, Resolved ctx, PersistedEvent event) {
    if (ctx.assigneeUserId() == null) {
      return ruleDestinationIds;
    }
    List<OverrideRow> overrides;
    try {
      overrides =
          userRouting.findOverridesForAssignee(
              ctx.orgId(), ctx.assigneeUserId(), event.projectId());
    } catch (RuntimeException e) {
      log.warn(
          "user-routing lookup failed for assignee {} on issue {}; falling back to rule defaults: {}",
          ctx.assigneeUserId(),
          event.issueId(),
          e.getMessage());
      return ruleDestinationIds;
    }
    if (overrides.isEmpty()) {
      return ruleDestinationIds;
    }
    boolean replace =
        overrides.stream().anyMatch(o -> o.mode() == UserAlertRoutingLookup.Mode.REPLACE);
    LinkedHashSet<Long> merged = new LinkedHashSet<>(ruleDestinationIds.size() + overrides.size());
    if (!replace) {
      merged.addAll(ruleDestinationIds);
    }
    for (OverrideRow row : overrides) {
      merged.add(row.destinationId());
    }
    return new ArrayList<>(merged);
  }

  private static List<Long> readDestinationIds(JsonNode actions) {
    if (actions == null || actions.isNull()) return List.of();
    JsonNode ids = actions.path("destinationIds");
    if (!ids.isArray()) return List.of();
    List<Long> out = new ArrayList<>(ids.size());
    for (JsonNode id : ids) {
      if (id.isNumber()) out.add(id.numberValue().longValue());
    }
    return out;
  }

  private static Alert buildAlert(AlertRule rule, PersistedEvent event, Resolved ctx) {
    return new Alert(
        rule.id(),
        rule.name(),
        event.projectId(),
        ctx.projectSlug(),
        ctx.orgSlug(),
        event.issueId(),
        ctx.issueTitle(),
        event.level(),
        event.occurrenceCount(),
        event.firstSeenAt(),
        event.lastSeenAt());
  }
}

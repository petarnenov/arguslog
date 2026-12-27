package org.arguslog.worker.alert.application;

import java.util.List;
import org.arguslog.worker.alert.domain.AlertRule;
import org.arguslog.worker.event.domain.PersistedEvent;

/** Drives one persisted event through rule evaluation; returns matched rules for the dispatcher. */
public interface EvaluatePersistedEventUseCase {
  List<AlertRule> evaluate(PersistedEvent event);
}

package org.arguslog.worker.alert.application.port;

import java.util.List;
import org.arguslog.worker.alert.domain.AlertRule;

/** Read-only access to enabled alert rules for a project. Fronted by Caffeine in P4. */
public interface AlertRuleRepository {
  List<AlertRule> enabledForProject(long projectId);
}

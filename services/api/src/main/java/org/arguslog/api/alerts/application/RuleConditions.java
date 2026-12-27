package org.arguslog.api.alerts.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * When an alert rule matches. Every clause is optional; no clause means "always match". Absent
 * clauses stay out of the stored JSON, which the worker reads.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RuleConditions(
    LevelClause level, String firstSeenWindow, Integer occurrenceThreshold, TagClause tag) {

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record LevelClause(List<String> in) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record TagClause(String key, List<String> in) {}
}

package org.arguslog.api.alerts.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.arguslog.api.alerts.application.RuleConditions;

/*
 * Typed shape of the alert rule conditions JSON. Mirrors the DSL the worker actually evaluates (see
 * {@code RuleEvaluator}): {@code level.in}, {@code firstSeenWindow}, {@code occurrenceThreshold},
 * {@code tag.{key,in}}. All clauses optional; an empty conditions object means "always match".
 *
 * <p>{@code @JsonIgnoreProperties(ignoreUnknown=true)} is load-bearing — older JSONB rows may carry
 * unknown clauses the api hasn't taught itself yet (forward-compat is intentional, the worker
 * over-matches until it catches up). Dropping unknown fields on deserialize keeps GET working
 * through those upgrades.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record AlertRuleConditions(
    LevelClause level, String firstSeenWindow, Integer occurrenceThreshold, TagClause tag) {

  RuleConditions toRuleConditions() {
    return new RuleConditions(
        level == null ? null : new RuleConditions.LevelClause(level.in()),
        firstSeenWindow,
        occurrenceThreshold,
        tag == null ? null : new RuleConditions.TagClause(tag.key(), tag.in()));
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  @Schema(name = "LevelClause")
  public record LevelClause(List<String> in) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  @Schema(name = "TagClause")
  public record TagClause(String key, List<String> in) {}
}

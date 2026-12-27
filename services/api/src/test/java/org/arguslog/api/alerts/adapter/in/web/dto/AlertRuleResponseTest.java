package org.arguslog.api.alerts.adapter.in.web.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.arguslog.api.alerts.domain.AlertRule;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class AlertRuleResponseTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void unreadableStoredJsonAnswersEmptyClausesWithoutTheRawText() {
    JsonNode handEdited = mapper.readTree("\"level=error AND oops, edited by hand\"");
    AlertRule rule =
        new AlertRule(1, 101, "Errors", handEdited, handEdited, 60, true, Instant.EPOCH);

    AlertRuleResponse response = AlertRuleResponse.from(rule, mapper);

    assertThat(response.conditions()).isEqualTo(new AlertRuleConditions(null, null, null, null));
    assertThat(response.actions()).isEqualTo(new AlertRuleActions(List.of()));
    assertThat(mapper.writeValueAsString(response)).doesNotContain("edited by hand");
  }
}

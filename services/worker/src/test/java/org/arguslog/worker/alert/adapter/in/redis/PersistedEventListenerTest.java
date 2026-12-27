package org.arguslog.worker.alert.adapter.in.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import org.arguslog.worker.alert.application.EvaluatePersistedEventUseCase;
import org.arguslog.worker.stream.application.port.StreamEntryHandler.Outcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class PersistedEventListenerTest {

  @Mock EvaluatePersistedEventUseCase useCase;

  @Test
  void evaluatedEntryIsAcknowledged() {
    assertThat(listener().handle("1-0", fields())).isEqualTo(Outcome.ACKNOWLEDGE);
    verify(useCase).evaluate(any());
  }

  @Test
  void entryIsAcknowledgedEvenWhenEvaluationFails() {
    when(useCase.evaluate(any())).thenThrow(new IllegalStateException("database down"));

    assertThat(listener().handle("1-0", fields())).isEqualTo(Outcome.ACKNOWLEDGE);
  }

  @Test
  void malformedEntryIsAcknowledgedWithoutEvaluation() {
    assertThat(listener().handle("1-0", Map.of("issueId", "nope"))).isEqualTo(Outcome.ACKNOWLEDGE);
    verify(useCase, never()).evaluate(any());
  }

  private PersistedEventListener listener() {
    return new PersistedEventListener(useCase, new ObjectMapper());
  }

  private static Map<String, String> fields() {
    Map<String, String> fields = new HashMap<>();
    fields.put("issueId", "1");
    fields.put("projectId", "2");
    fields.put("level", "error");
    fields.put("occurrenceCount", "3");
    fields.put("firstSeenAt", "2026-05-05T12:00:00Z");
    fields.put("lastSeenAt", "2026-05-05T12:00:00Z");
    return fields;
  }
}

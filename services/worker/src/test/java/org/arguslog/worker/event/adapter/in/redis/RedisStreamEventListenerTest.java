package org.arguslog.worker.event.adapter.in.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.arguslog.worker.event.application.ProcessEventUseCase;
import org.arguslog.worker.event.application.ProcessEventUseCase.Result;
import org.arguslog.worker.event.domain.IncomingEvent;
import org.arguslog.worker.stream.application.port.StreamEntryHandler.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RedisStreamEventListenerTest {

  private static final String ENTRY_ID = "1700000000000-0";

  @Mock ProcessEventUseCase useCase;

  RedisStreamEventListener listener;

  @BeforeEach
  void setUp() {
    listener = new RedisStreamEventListener(useCase);
  }

  @Test
  void persistedResultIsAcked() {
    when(useCase.process(any(IncomingEvent.class))).thenReturn(new Result.Persisted(7L, true));

    assertThat(listener.handle(ENTRY_ID, sampleFields())).isEqualTo(Outcome.ACKNOWLEDGE);
  }

  @Test
  void salvagedResultIsAcked() {
    when(useCase.process(any(IncomingEvent.class))).thenReturn(new Result.SalvagedAsUnknown(99L));

    assertThat(listener.handle(ENTRY_ID, sampleFields())).isEqualTo(Outcome.ACKNOWLEDGE);
  }

  @Test
  void retryableResultDoesNotAck() {
    when(useCase.process(any(IncomingEvent.class)))
        .thenReturn(new Result.Retryable("connection lost"));

    assertThat(listener.handle(ENTRY_ID, sampleFields())).isEqualTo(Outcome.KEEP);
  }

  @Test
  void rejectedResultIsAcked() {
    when(useCase.process(any(IncomingEvent.class)))
        .thenReturn(new Result.Rejected("constraint violated"));

    assertThat(listener.handle(ENTRY_ID, sampleFields())).isEqualTo(Outcome.ACKNOWLEDGE);
  }

  @Test
  void malformedPayloadIsAckedSoTheStreamDoesNotLoopOnPoisonInput() {
    Map<String, String> bad = new HashMap<>();
    bad.put("eventId", "not-a-uuid");

    assertThat(listener.handle("123-0", bad)).isEqualTo(Outcome.ACKNOWLEDGE);
    verify(useCase, never()).process(any());
  }

  private static Map<String, String> sampleFields() {
    Map<String, String> v = new HashMap<>();
    v.put("eventId", UUID.randomUUID().toString());
    v.put("projectId", "101");
    v.put("dsnPublicKey", "pk");
    v.put("receivedAt", "2026-05-05T12:00:00Z");
    v.put("rawPayload", "{}");
    v.put("clientIp", "127.0.0.1");
    v.put("userAgent", "JUnit");
    return v;
  }
}

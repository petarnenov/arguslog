package org.arguslog.worker.event.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.TransactionOperations;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import org.arguslog.worker.event.application.port.EventRejectedException;
import org.arguslog.worker.event.application.port.RetryableStorageException;
import org.arguslog.worker.event.domain.Fingerprint;
import org.arguslog.worker.event.domain.IncomingEvent;
import org.junit.jupiter.api.Test;

class JdbcEventStoreFailureTest {

  @Test
  void dataAndConstraintErrorsAreRejectedForGood() {
    for (String sqlState : new String[] {"22P02", "22001", "23503", "23505"}) {
      assertThatThrownBy(() -> persistFailingWith(new SQLException("payload text", sqlState)))
          .isInstanceOf(EventRejectedException.class)
          .hasMessage("rejected by the database, SQLSTATE " + sqlState);
    }
  }

  @Test
  void otherDatabaseErrorsAreRetryable() {
    for (String sqlState : new String[] {"08006", "40001", "42P01", "57014"}) {
      assertThatThrownBy(() -> persistFailingWith(new SQLException("payload text", sqlState)))
          .as(sqlState)
          .isInstanceOf(RetryableStorageException.class)
          .hasMessageNotContaining("payload text");
    }
  }

  @SuppressWarnings("unchecked") // mock of a generic interface
  private static void persistFailingWith(SQLException failure) {
    TransactionOperations<Connection> transactions = mock(TransactionOperations.class);
    when(transactions.executeWrite(any())).thenThrow(new RuntimeException(failure));
    IncomingEvent event =
        new IncomingEvent(UUID.randomUUID(), 1L, "pk", Instant.EPOCH, "{}", "ip", "ua");
    new JdbcEventStore(mock(JdbcOperations.class), transactions)
        .persist(event, new Fingerprint("h", "t", null, Fingerprint.Level.ERROR), null);
  }
}

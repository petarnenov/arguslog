package org.arguslog.worker.scheduling.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class PostgresAdvisoryJobLockFailureTest {

  @Test
  void aJobDoesNotRunWhenNoConnectionCanBeHad() throws SQLException {
    DataSource unavailable = mock(DataSource.class);
    SQLException refused = new SQLException("connection refused");
    when(unavailable.getConnection()).thenThrow(refused);
    AtomicInteger runs = new AtomicInteger();

    assertThatThrownBy(
            () ->
                new PostgresAdvisoryJobLock(unavailable)
                    .runExclusively("purge", runs::incrementAndGet))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("could not take the lock of job purge")
        .hasCause(refused);
    assertThat(runs).hasValue(0);
  }
}

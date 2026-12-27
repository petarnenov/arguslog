package org.arguslog.worker.scheduling.adapter.out.postgres;

import com.zaxxer.hikari.HikariDataSource;
import io.micronaut.data.connection.jdbc.advice.DelegatingDataSource;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.arguslog.worker.scheduling.application.port.JobLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A Postgres advisory lock held for as long as the job runs. It belongs to its database session, so
 * it takes a connection of its own and is released by the database if this replica dies.
 */
@Singleton
public class PostgresAdvisoryJobLock implements JobLock {

  private static final Logger log = LoggerFactory.getLogger(PostgresAdvisoryJobLock.class);
  private static final String LOCK_SQL = "SELECT pg_try_advisory_lock(hashtextextended(?, 0))";
  private static final String UNLOCK_SQL = "SELECT pg_advisory_unlock(hashtextextended(?, 0))";

  private final DataSource pool;

  public PostgresAdvisoryJobLock(DataSource dataSource) {
    // The injected data source only hands out the connection of an ongoing transaction.
    this.pool = DelegatingDataSource.unwrapDataSource(dataSource);
  }

  @Override
  public void runExclusively(String name, Runnable work) {
    try (Connection connection = pool.getConnection()) {
      if (!call(connection, LOCK_SQL, name)) {
        log.info("job {} is running on another replica; skipping", name);
        return;
      }
      try {
        work.run();
      } finally {
        unlock(connection, name);
      }
    } catch (SQLException e) {
      throw new IllegalStateException("could not take the lock of job " + name, e);
    }
  }

  /** A connection that may still hold the lock is closed for good instead of being pooled. */
  private void unlock(Connection connection, String name) {
    try {
      if (!call(connection, UNLOCK_SQL, name)) {
        log.warn("the lock of job {} was not held at release", name);
      }
    } catch (SQLException e) {
      log.warn("could not release the lock of job {}; discarding its connection", name, e);
      ((HikariDataSource) pool).evictConnection(connection);
    }
  }

  private static boolean call(Connection connection, String sql, String name) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, name);
      try (ResultSet rows = statement.executeQuery()) {
        rows.next();
        return rows.getBoolean(1);
      }
    }
  }
}

package org.arguslog.api.adapter.out.postgres;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Statement plumbing shared by the adapters; the caller owns the transaction-bound connection. */
final class Sql {

  @FunctionalInterface
  interface RowReader<T> {
    T read(ResultSet row) throws SQLException;
  }

  @FunctionalInterface
  interface RowConsumer {
    void accept(ResultSet row) throws SQLException;
  }

  /** An argument whose SQL type PostgreSQL cannot infer from the statement. */
  record Typed(Object value, int sqlType) {}

  private Sql() {}

  static void forEach(Connection connection, String sql, RowConsumer consumer, Object... args)
      throws SQLException {
    try (PreparedStatement statement = prepare(connection, sql, args);
        ResultSet rows = statement.executeQuery()) {
      while (rows.next()) {
        consumer.accept(rows);
      }
    }
  }

  static <T> List<T> list(Connection connection, String sql, RowReader<T> reader, Object... args)
      throws SQLException {
    List<T> out = new ArrayList<>();
    forEach(connection, sql, row -> out.add(reader.read(row)), args);
    return out;
  }

  static <T> Optional<T> first(
      Connection connection, String sql, RowReader<T> reader, Object... args) throws SQLException {
    try (PreparedStatement statement = prepare(connection, sql, args);
        ResultSet rows = statement.executeQuery()) {
      return rows.next() ? Optional.ofNullable(reader.read(rows)) : Optional.empty();
    }
  }

  static int update(Connection connection, String sql, Object... args) throws SQLException {
    try (PreparedStatement statement = prepare(connection, sql, args)) {
      return statement.executeUpdate();
    }
  }

  /** Scopes the row-level security policies to one organization until the transaction ends. */
  static void pinOrganization(Connection connection, long orgId) throws SQLException {
    first(
        connection,
        "SELECT set_config('arguslog.org_id', ?, true)",
        row -> row.getString(1),
        String.valueOf(orgId));
  }

  private static PreparedStatement prepare(Connection connection, String sql, Object[] args)
      throws SQLException {
    PreparedStatement statement = connection.prepareStatement(sql);
    try {
      for (int i = 0; i < args.length; i++) {
        bind(statement, i + 1, args[i]);
      }
    } catch (SQLException e) {
      statement.close();
      throw e;
    }
    return statement;
  }

  private static void bind(PreparedStatement statement, int index, Object arg) throws SQLException {
    if (arg instanceof Typed typed) {
      if (typed.value() == null) {
        statement.setNull(index, typed.sqlType());
      } else {
        statement.setObject(index, typed.value(), typed.sqlType());
      }
    } else if (arg == null) {
      statement.setNull(index, Types.NULL);
    } else {
      statement.setObject(index, arg);
    }
  }
}

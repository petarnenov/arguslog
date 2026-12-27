package org.arguslog.api.releases.adapter.out.postgres;

import java.sql.PreparedStatement;
import java.sql.SQLException;

@FunctionalInterface
interface SqlWork<T> {
  T run(PreparedStatement statement) throws SQLException;
}

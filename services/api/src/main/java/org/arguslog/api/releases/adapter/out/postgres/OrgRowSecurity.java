package org.arguslog.api.releases.adapter.out.postgres;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

// The setting is transaction-local, so callers must pass the transaction-bound connection that also
// runs the query it protects.
final class OrgRowSecurity {

  private OrgRowSecurity() {}

  static void pin(Connection connection, long orgId) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT set_config('arguslog.org_id', ?, true)")) {
      statement.setString(1, String.valueOf(orgId));
      statement.execute();
    }
  }
}

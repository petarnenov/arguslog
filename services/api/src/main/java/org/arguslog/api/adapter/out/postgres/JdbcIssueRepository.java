package org.arguslog.api.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.arguslog.api.application.CursorCodec;
import org.arguslog.api.application.ListIssuesUseCase.AssigneeFilter;
import org.arguslog.api.application.port.IssueRepository;
import org.arguslog.api.domain.Issue;
import org.arguslog.api.security.application.port.CurrentOrganization;

@Singleton
public class JdbcIssueRepository implements IssueRepository {

  // Tuple comparison `(last_seen_at, id) < (?,?)` gives a strict cursor without ties; the
  // optional status / level / search / assignee filters are coalesced through CASE / IS NULL
  // so the same prepared statement serves every combination and PG can plan it once.
  //
  // searchText: NULL → match all; non-null → ILIKE substring on (title, culprit).
  // assignee_mode:
  //   NULL  → no assignee filter (match all)
  //   ''    → unassigned only (assignee_user_id IS NULL)
  //   <uuid string> → exact match on that user
  // LEFT JOIN on releases brings back the version string for "first seen in vX.Y.Z" rendering
  // without a separate round-trip. The join is cheap because first_seen_release_id is indexed
  // (V35) and the typical column is NULL.
  private static final String PAGE_SQL =
      """
      SELECT i.id, i.project_id, i.fingerprint, i.status::text, i.level::text, i.title, i.culprit,
             i.first_seen_at, i.last_seen_at, i.occurrence_count, i.assignee_user_id,
             i.first_seen_release_id, r.version AS first_seen_release_version,
             i.ai_analysis, i.ai_analysis_model, i.ai_analyzed_at
        FROM issues i
        LEFT JOIN releases r ON r.id = i.first_seen_release_id
       WHERE i.project_id = ?
         AND (?::issue_status IS NULL OR i.status = ?::issue_status)
         AND (?::event_level  IS NULL OR i.level  = ?::event_level)
         AND (?::text IS NULL OR (i.title ILIKE ?::text OR COALESCE(i.culprit,'') ILIKE ?::text))
         AND (?::text IS NULL
              OR (?::text = '' AND i.assignee_user_id IS NULL)
              OR (?::text <> '' AND i.assignee_user_id = ?::uuid))
         AND (? IS NULL OR (i.last_seen_at, i.id) < (?::timestamptz, ?::bigint))
       ORDER BY i.last_seen_at DESC, i.id DESC
       LIMIT ?
      """;

  private static final String FIND_BY_PROJECT_AND_ID_SQL =
      """
      SELECT i.id, i.project_id, i.fingerprint, i.status::text, i.level::text, i.title, i.culprit,
             i.first_seen_at, i.last_seen_at, i.occurrence_count, i.assignee_user_id,
             i.first_seen_release_id, r.version AS first_seen_release_version,
             i.ai_analysis, i.ai_analysis_model, i.ai_analyzed_at
        FROM issues i
        LEFT JOIN releases r ON r.id = i.first_seen_release_id
       WHERE i.project_id = ? AND i.id = ?
      """;

  // V35's partial index `idx_issues_first_seen_release ON issues(first_seen_release_id, project_id)
  // WHERE first_seen_release_id IS NOT NULL` covers this exactly. Sort is (first_seen_at desc, id
  // desc) for stable newest-first; project_id is in the WHERE to keep multi-tenant safe (RLS would
  // catch any leak, but defense-in-depth).
  private static final String ISSUES_INTRODUCED_IN_RELEASE_SQL =
      """
      SELECT i.id, i.project_id, i.fingerprint, i.status::text, i.level::text, i.title, i.culprit,
             i.first_seen_at, i.last_seen_at, i.occurrence_count, i.assignee_user_id,
             i.first_seen_release_id, r.version AS first_seen_release_version,
             i.ai_analysis, i.ai_analysis_model, i.ai_analyzed_at
        FROM issues i
        LEFT JOIN releases r ON r.id = i.first_seen_release_id
       WHERE i.project_id = ? AND i.first_seen_release_id = ?
       ORDER BY i.first_seen_at DESC, i.id DESC
       LIMIT ?
      """;

  private final JdbcOperations jdbc;
  private final CurrentOrganization organization;

  public JdbcIssueRepository(JdbcOperations jdbc, CurrentOrganization organization) {
    this.jdbc = jdbc;
    this.organization = organization;
  }

  @Override
  @Transactional(readOnly = true)
  public List<Issue> page(
      long projectId,
      Optional<Issue.Status> status,
      Optional<Issue.Level> level,
      Optional<String> searchText,
      Optional<AssigneeFilter> assignee,
      Optional<CursorCodec.LongCursor> cursor,
      int limit) {

    String statusValue = status.map(Issue.Status::dbValue).orElse(null);
    String levelValue = level.map(Issue.Level::dbValue).orElse(null);
    // Wrap the search text with %…% on both sides so ILIKE matches anywhere in the column.
    // Blank inputs are treated as "no filter" — defensive against the frontend sending an
    // empty string instead of dropping the param.
    String searchPattern =
        searchText.map(String::trim).filter(s -> !s.isEmpty()).map(s -> "%" + s + "%").orElse(null);
    // Encode the assignee filter as a single text mode arg used three times in the SQL:
    //   null → no filter; "" → unassigned-only; "<uuid>" → match exact user.
    String assigneeMode =
        assignee
            .map(
                f ->
                    switch (f) {
                      case AssigneeFilter.User u -> u.userId().toString();
                      case AssigneeFilter.Unassigned __ -> "";
                    })
            .orElse(null);
    Timestamp cursorTs = cursor.map(c -> Timestamp.from(c.instant())).orElse(null);
    Long cursorId = cursor.map(CursorCodec.LongCursor::id).orElse(null);
    Boolean cursorPresence = cursor.isPresent() ? Boolean.TRUE : null;

    Object[] args = {
      projectId,
      text(statusValue),
      text(statusValue),
      text(levelValue),
      text(levelValue),
      text(searchPattern),
      text(searchPattern),
      text(searchPattern),
      text(assigneeMode),
      text(assigneeMode),
      text(assigneeMode),
      text(assigneeMode),
      new Sql.Typed(cursorPresence, Types.BOOLEAN),
      new Sql.Typed(cursorTs, Types.TIMESTAMP),
      new Sql.Typed(cursorId, Types.BIGINT),
      limit
    };

    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          return Sql.list(connection, PAGE_SQL, JdbcIssueRepository::mapRow, args);
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Issue> findByProjectAndId(long projectId, long issueId) {
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          return find(connection, projectId, issueId);
        });
  }

  @Override
  @Transactional
  public Optional<Issue> updateStatus(long projectId, long issueId, Issue.Status status) {
    // The cast to issue_status ensures we surface a 400 (rather than silently miss) if the
    // dbValue() ever drifts from the enum members.
    return updateIssue(
        projectId,
        issueId,
        "UPDATE issues SET status = ?::issue_status WHERE project_id = ? AND id = ?",
        status.dbValue(),
        projectId,
        issueId);
  }

  @Override
  @Transactional
  public Optional<Issue> updateAssignee(long projectId, long issueId, UUID assigneeUserId) {
    return updateIssue(
        projectId,
        issueId,
        "UPDATE issues SET assignee_user_id = ? WHERE project_id = ? AND id = ?",
        assigneeUserId,
        projectId,
        issueId);
  }

  @Override
  @Transactional
  public Optional<Issue> updateAiAnalysis(
      long projectId, long issueId, String analysis, String model) {
    // Stamp all three columns in one UPDATE. ai_analyzed_at uses `now()` (UTC postgres clock)
    // rather than a caller-supplied Instant so the timestamp is monotonically server-side and
    // unfakeable by a malicious agent.
    return updateIssue(
        projectId,
        issueId,
        """
        UPDATE issues
           SET ai_analysis        = ?,
               ai_analysis_model  = ?,
               ai_analyzed_at     = now()
         WHERE project_id = ? AND id = ?
        """,
        analysis,
        model,
        projectId,
        issueId);
  }

  @Override
  @Transactional(readOnly = true)
  public List<Issue> listIntroducedInRelease(long projectId, long releaseId, int limit) {
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          return Sql.list(
              connection,
              ISSUES_INTRODUCED_IN_RELEASE_SQL,
              JdbcIssueRepository::mapRow,
              projectId,
              releaseId,
              limit);
        });
  }

  private Optional<Issue> updateIssue(long projectId, long issueId, String sql, Object... args) {
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          if (Sql.update(connection, sql, args) == 0) return Optional.empty();
          return find(connection, projectId, issueId);
        });
  }

  private static Optional<Issue> find(Connection connection, long projectId, long issueId)
      throws SQLException {
    return Sql.first(
        connection, FIND_BY_PROJECT_AND_ID_SQL, JdbcIssueRepository::mapRow, projectId, issueId);
  }

  /**
   * RLS policies on issues / projects filter to the request's tenant. Refusing to run a
   * tenant-scoped query with no tenant is the correct behavior, not a quiet "show everything".
   */
  private void pinOrganization(Connection connection) throws SQLException {
    Sql.pinOrganization(connection, organization.require());
  }

  private static Sql.Typed text(String value) {
    return new Sql.Typed(value, Types.VARCHAR);
  }

  private static Issue mapRow(ResultSet rs) throws SQLException {
    Object assigneeObj = rs.getObject("assignee_user_id");
    UUID assignee = assigneeObj instanceof UUID u ? u : null;
    long releaseIdRaw = rs.getLong("first_seen_release_id");
    Long releaseId = rs.wasNull() ? null : releaseIdRaw;
    Timestamp analyzedAtTs = rs.getTimestamp("ai_analyzed_at");
    Instant analyzedAt = analyzedAtTs == null ? null : analyzedAtTs.toInstant();
    return new Issue(
        rs.getLong("id"),
        rs.getLong("project_id"),
        rs.getString("fingerprint"),
        Issue.Status.fromString(rs.getString("status")),
        Issue.Level.fromString(rs.getString("level")),
        rs.getString("title"),
        rs.getString("culprit"),
        rs.getTimestamp("first_seen_at").toInstant(),
        rs.getTimestamp("last_seen_at").toInstant(),
        rs.getLong("occurrence_count"),
        assignee,
        releaseId,
        rs.getString("first_seen_release_version"),
        rs.getString("ai_analysis"),
        rs.getString("ai_analysis_model"),
        analyzedAt);
  }
}

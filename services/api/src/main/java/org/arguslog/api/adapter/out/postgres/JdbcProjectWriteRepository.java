package org.arguslog.api.adapter.out.postgres;

import io.micronaut.data.jdbc.runtime.JdbcOperations;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.arguslog.api.application.ProjectUseCase.DuplicateProjectException;
import org.arguslog.api.application.dto.ProjectStats;
import org.arguslog.api.application.dto.ProjectStats.DailyEventBucket;
import org.arguslog.api.application.port.ProjectWriteRepository;
import org.arguslog.api.domain.GitProvider;
import org.arguslog.api.domain.Project;
import org.arguslog.api.security.application.port.CurrentOrganization;

@Singleton
public class JdbcProjectWriteRepository implements ProjectWriteRepository {

  private static final int SPARKLINE_DAYS = 14;

  private static final String INSERT =
      """
      INSERT INTO projects (org_id, slug, name, platform, git_provider, git_repo)
      VALUES (?, ?, ?, ?, ?, ?)
      ON CONFLICT (org_id, slug) DO NOTHING
      RETURNING id, created_at
      """;

  private static final String LIST_LIVE =
      """
      SELECT id, org_id, slug, name, platform, created_at, git_provider, git_repo
        FROM projects
       WHERE org_id = ? AND archived_at IS NULL
       ORDER BY slug ASC
      """;

  private static final String ARCHIVE =
      """
      UPDATE projects
         SET archived_at = NOW()
       WHERE org_id = ? AND id = ? AND archived_at IS NULL
      """;

  private static final String RENAME =
      """
      UPDATE projects
         SET name = ?
       WHERE org_id = ? AND id = ? AND archived_at IS NULL
      """;

  private static final String UPDATE_GIT_REPO =
      """
      UPDATE projects
         SET git_provider = ?, git_repo = ?
       WHERE org_id = ? AND id = ? AND archived_at IS NULL
      """;

  private static final String FIND_LIVE =
      """
      SELECT id, org_id, slug, name, platform, created_at, git_provider, git_repo
        FROM projects
       WHERE org_id = ? AND id = ? AND archived_at IS NULL
      """;

  private static final String UNRESOLVED_COUNTS =
      """
      SELECT i.project_id, COUNT(*)::int AS n
        FROM issues i
        JOIN projects p ON p.id = i.project_id
       WHERE p.org_id = ?
         AND p.archived_at IS NULL
         AND i.status = 'unresolved'
       GROUP BY i.project_id
      """;

  private static final String LAST_EVENTS =
      """
      SELECT e.project_id, MAX(e.received_at) AS last_at
        FROM events e
        JOIN projects p ON p.id = e.project_id
       WHERE p.org_id = ?
         AND p.archived_at IS NULL
       GROUP BY e.project_id
      """;

  private static final String DAILY_EVENTS =
      """
      SELECT e.project_id,
             date_trunc('day', e.received_at AT TIME ZONE 'UTC')::date AS day,
             COUNT(*)::bigint AS n
        FROM events e
        JOIN projects p ON p.id = e.project_id
       WHERE p.org_id = ?
         AND p.archived_at IS NULL
         AND e.received_at > NOW() - INTERVAL '14 days'
       GROUP BY e.project_id, day
       ORDER BY e.project_id, day
      """;

  private final JdbcOperations jdbc;
  private final CurrentOrganization organization;

  public JdbcProjectWriteRepository(JdbcOperations jdbc, CurrentOrganization organization) {
    this.jdbc = jdbc;
    this.organization = organization;
  }

  @Override
  @Transactional
  public Project create(
      long orgId,
      String slug,
      String name,
      String platform,
      GitProvider gitProvider,
      String gitRepo) {
    // ON CONFLICT DO NOTHING avoids tx-poisoning under @Transactional and lets us surface a
    // domain-level duplicate exception (mapped to 409 by the controller) instead of a 500.
    String providerDb = gitProvider == null ? null : gitProvider.dbValue();
    Optional<Project> inserted =
        jdbc.execute(
            connection -> {
              pinOrganization(connection);
              return Sql.first(
                  connection,
                  INSERT,
                  row ->
                      new Project(
                          row.getLong("id"),
                          orgId,
                          slug,
                          name,
                          platform,
                          row.getTimestamp("created_at").toInstant(),
                          gitProvider,
                          gitRepo),
                  orgId,
                  slug,
                  name,
                  platform,
                  providerDb,
                  gitRepo);
            });
    return inserted.orElseThrow(
        () ->
            new DuplicateProjectException(
                "A project with this name already exists in the organization. Please choose a different name."));
  }

  @Override
  @Transactional(readOnly = true)
  public List<Project> listForOrg(long orgId) {
    // archived_at IS NULL hides soft-archived projects from the default list;
    // the partial index idx_projects_org_live keeps this index-only.
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          return Sql.list(connection, LIST_LIVE, JdbcProjectWriteRepository::mapProject, orgId);
        });
  }

  @Override
  @Transactional
  public boolean archive(long orgId, long projectId) {
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          return Sql.update(connection, ARCHIVE, orgId, projectId) > 0;
        });
  }

  @Override
  @Transactional
  public Optional<Project> rename(long orgId, long projectId, String name) {
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          int updated = Sql.update(connection, RENAME, name, orgId, projectId);
          if (updated == 0) return Optional.empty();
          return findLive(connection, orgId, projectId);
        });
  }

  @Override
  @Transactional
  public Optional<Project> updateGitRepo(
      long orgId, long projectId, GitProvider provider, String repo) {
    String providerDb = provider == null ? null : provider.dbValue();
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          int updated = Sql.update(connection, UPDATE_GIT_REPO, providerDb, repo, orgId, projectId);
          if (updated == 0) return Optional.empty();
          return findLive(connection, orgId, projectId);
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Project> find(long orgId, long projectId) {
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          return findLive(connection, orgId, projectId);
        });
  }

  @Override
  @Transactional(readOnly = true)
  public Map<Long, ProjectStats> statsForOrg(long orgId) {
    return jdbc.execute(
        connection -> {
          pinOrganization(connection);
          return queryStats(connection, orgId);
        });
  }

  private static Map<Long, ProjectStats> queryStats(Connection connection, long orgId)
      throws SQLException {
    // 1. Unresolved issue counts per project.
    Map<Long, Integer> unresolved = new HashMap<>();
    Sql.forEach(
        connection,
        UNRESOLVED_COUNTS,
        row -> unresolved.put(row.getLong("project_id"), row.getInt("n")),
        orgId);

    // 2. Events in last 24h.
    Map<Long, Long> events24h = countEvents(connection, orgId, "24 hours");
    // 3. Events in last 7d.
    Map<Long, Long> events7d = countEvents(connection, orgId, "7 days");

    // 4. Last event timestamp per project.
    Map<Long, Instant> lastEvent = new HashMap<>();
    Sql.forEach(
        connection,
        LAST_EVENTS,
        row -> {
          Timestamp ts = row.getTimestamp("last_at");
          if (ts != null) lastEvent.put(row.getLong("project_id"), ts.toInstant());
        },
        orgId);

    // 5. Daily event buckets for the last 14 days.
    Map<Long, Map<LocalDate, Long>> buckets = new HashMap<>();
    Sql.forEach(
        connection,
        DAILY_EVENTS,
        row -> {
          long pid = row.getLong("project_id");
          LocalDate day = row.getDate("day").toLocalDate();
          long n = row.getLong("n");
          buckets.computeIfAbsent(pid, k -> new HashMap<>()).put(day, n);
        },
        orgId);

    // Compose one ProjectStats per project that appears in any of the maps above.
    Set<Long> projectIds = new HashSet<>();
    projectIds.addAll(unresolved.keySet());
    projectIds.addAll(events24h.keySet());
    projectIds.addAll(events7d.keySet());
    projectIds.addAll(lastEvent.keySet());
    projectIds.addAll(buckets.keySet());

    Map<Long, ProjectStats> out = new LinkedHashMap<>();
    LocalDate today = LocalDate.now(ZoneOffset.UTC);
    for (long pid : projectIds) {
      Map<LocalDate, Long> hits = buckets.getOrDefault(pid, Map.of());
      List<DailyEventBucket> series = new ArrayList<>(SPARKLINE_DAYS);
      for (int i = SPARKLINE_DAYS - 1; i >= 0; i--) {
        LocalDate day = today.minusDays(i);
        series.add(new DailyEventBucket(day, hits.getOrDefault(day, 0L)));
      }
      out.put(
          pid,
          new ProjectStats(
              unresolved.getOrDefault(pid, 0),
              events24h.getOrDefault(pid, 0L),
              events7d.getOrDefault(pid, 0L),
              lastEvent.get(pid),
              List.copyOf(series)));
    }
    return out;
  }

  private static Map<Long, Long> countEvents(Connection connection, long orgId, String interval)
      throws SQLException {
    Map<Long, Long> out = new HashMap<>();
    // String concatenation for the interval is safe because the caller passes a literal —
    // never user input — and keeps the receivedAt filter an inline interval.
    Sql.forEach(
        connection,
        "SELECT e.project_id, COUNT(*)::bigint AS n "
            + "FROM events e JOIN projects p ON p.id = e.project_id "
            + "WHERE p.org_id = ? AND p.archived_at IS NULL "
            + "AND e.received_at > NOW() - INTERVAL '"
            + interval
            + "' "
            + "GROUP BY e.project_id",
        row -> out.put(row.getLong("project_id"), row.getLong("n")),
        orgId);
    return out;
  }

  // Treat archived projects as "not found" for application-level lookups so a bookmarked URL
  // stops resolving once a project is archived; raw history (issues/events) is still queryable
  // directly by project_id from the worker.
  private static Optional<Project> findLive(Connection connection, long orgId, long projectId)
      throws SQLException {
    return Sql.first(
        connection, FIND_LIVE, JdbcProjectWriteRepository::mapProject, orgId, projectId);
  }

  private void pinOrganization(Connection connection) throws SQLException {
    Sql.pinOrganization(connection, organization.require());
  }

  private static Project mapProject(ResultSet rs) throws SQLException {
    return new Project(
        rs.getLong("id"),
        rs.getLong("org_id"),
        rs.getString("slug"),
        rs.getString("name"),
        rs.getString("platform"),
        rs.getTimestamp("created_at").toInstant(),
        GitProvider.fromDbValue(rs.getString("git_provider")).orElse(null),
        rs.getString("git_repo"));
  }
}

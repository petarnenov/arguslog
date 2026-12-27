package org.arguslog.worker.characterisation.support;

/** An organisation with one project. */
public record SeededProject(long orgId, long projectId, String slug) {

  public static SeededProject create(Database database, String slug) {
    long orgId =
        database.insert(
            "INSERT INTO organizations (slug, name) VALUES (?, ?) RETURNING id", slug, slug);
    long projectId =
        database.insert(
            "INSERT INTO projects (org_id, slug, name, platform)"
                + " VALUES (?, ?, ?, 'javascript') RETURNING id",
            orgId,
            slug,
            slug);
    return new SeededProject(orgId, projectId, slug);
  }

  public long issue(Database database, String title) {
    return database.insert(
        "INSERT INTO issues (project_id, fingerprint, status, level, title, first_seen_at,"
            + " last_seen_at, occurrence_count)"
            + " VALUES (?, ?, 'unresolved', 'error', ?, now(), now(), 1) RETURNING id",
        projectId,
        title,
        title);
  }

  /** Events persisted for this project. */
  public String eventCount(Database database) {
    return database.value("SELECT count(*) FROM events WHERE project_id = " + projectId);
  }

  public String issueCount(Database database) {
    return database.value("SELECT count(*) FROM issues WHERE project_id = " + projectId);
  }
}

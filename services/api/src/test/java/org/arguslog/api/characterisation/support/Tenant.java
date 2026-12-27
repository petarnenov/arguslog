package org.arguslog.api.characterisation.support;

/**
 * One organisation with its owner, a project, a release and an issue, all named after the owner.
 */
public record Tenant(Person owner, long orgId, long projectId, long releaseId, long issueId) {

  public static Tenant create(ApiService api, String name) {
    Database database = api.database();
    Person owner = api.person(name);
    long orgId =
        database.insert(
            "INSERT INTO organizations (slug, name) VALUES (?, ?) RETURNING id",
            name + "-org",
            name + " org");
    database.execute(
        "INSERT INTO org_members (org_id, user_id, role) VALUES (?, ?, 'owner')",
        orgId,
        owner.id());
    long projectId =
        database.insert(
            "INSERT INTO projects (org_id, slug, name, platform)"
                + " VALUES (?, ?, ?, 'javascript') RETURNING id",
            orgId,
            name + "-project",
            name + " project");
    long releaseId =
        database.insert(
            "INSERT INTO releases (project_id, version) VALUES (?, ?) RETURNING id",
            projectId,
            name + "-1.0");
    long issueId =
        database.insert(
            "INSERT INTO issues (project_id, fingerprint, title, occurrence_count)"
                + " VALUES (?, ?, ?, 1) RETURNING id",
            projectId,
            name + "-fingerprint",
            name + " issue");
    return new Tenant(owner, orgId, projectId, releaseId, issueId);
  }

  public String org() {
    return "/api/v1/orgs/" + orgId;
  }

  public String project() {
    return "/api/v1/projects/" + projectId;
  }
}

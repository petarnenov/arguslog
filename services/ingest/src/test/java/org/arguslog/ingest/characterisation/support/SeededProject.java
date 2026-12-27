package org.arguslog.ingest.characterisation.support;

import java.util.UUID;

/** An organisation with a regular-tier owner, one project and one active public key. */
public record SeededProject(long orgId, long projectId, String publicKey) {

  public static SeededProject create(Database database, String name) {
    UUID owner = UUID.randomUUID();
    database.execute(
        "INSERT INTO users (id, email, display_name) VALUES (?, ?, ?)",
        owner,
        name + "@example.test",
        name);
    long orgId =
        database.insert(
            "INSERT INTO organizations (slug, name) VALUES (?, ?) RETURNING id", name, name);
    database.execute(
        "INSERT INTO org_members (org_id, user_id, role) VALUES (?, ?, 'owner')", orgId, owner);
    long projectId =
        database.insert(
            "INSERT INTO projects (org_id, slug, name, platform)"
                + " VALUES (?, ?, ?, 'javascript') RETURNING id",
            orgId,
            name,
            name);
    String publicKey = "public-key-" + name;
    database.execute(
        "INSERT INTO project_keys (project_id, dsn_public, active) VALUES (?, ?, true)",
        projectId,
        publicKey);
    return new SeededProject(orgId, projectId, publicKey);
  }

  public String eventsPath() {
    return "/api/" + projectId + "/events";
  }
}

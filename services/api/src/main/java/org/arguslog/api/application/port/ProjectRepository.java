package org.arguslog.api.application.port;

import java.util.OptionalLong;

/** Read-side port for projects. Used by the access guard before it pins the organization. */
public interface ProjectRepository {
  OptionalLong findOrgIdForProject(long projectId);
}

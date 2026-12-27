package org.arguslog.api.security.application.port;

import java.util.Set;
import java.util.UUID;
import org.arguslog.api.security.domain.PatScope;
import org.jspecify.annotations.Nullable;

/** The authenticated caller of the current request. */
public sealed interface Actor {

  UUID userId();

  /** A signed-in user, with the profile claims of the identity token. */
  record DashboardSession(
      UUID userId,
      @Nullable String email,
      @Nullable String name,
      @Nullable String preferredUsername)
      implements Actor {

    /** The name claim, or the preferred username when the name is missing or blank. */
    public @Nullable String displayName() {
      return name == null || name.isBlank() ? preferredUsername : name;
    }
  }

  /** A personal access token acting for its owner. */
  record AccessToken(UUID userId, Set<PatScope> scopes) implements Actor {}
}

package org.arguslog.api.adapter.in.web.project;

import io.micronaut.http.HttpStatus;
import java.time.Instant;
import java.util.Map;
import org.arguslog.api.domain.GitProvider;

/** The branches of a project's Git repository cannot be listed; carries the problem to answer. */
public final class GitBranchesException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  private final HttpStatus status;
  private final String typeSlug;
  private final String title;
  private final transient Map<String, Object> properties;

  private GitBranchesException(
      HttpStatus status,
      String typeSlug,
      String title,
      String detail,
      Map<String, Object> properties) {
    super(detail);
    this.status = status;
    this.typeSlug = typeSlug;
    this.title = title;
    this.properties = properties;
  }

  public static GitBranchesException repositoryMissing() {
    return new GitBranchesException(
        HttpStatus.UNPROCESSABLE_ENTITY,
        "git-repo-missing",
        "Git repository not configured",
        "This project has no Git repository configured. Set one in Project settings.",
        Map.of());
  }

  public static GitBranchesException repositoryNotFound(GitProvider provider, String repo) {
    return new GitBranchesException(
        HttpStatus.NOT_FOUND,
        "git-repo-not-found",
        "Git repository not found",
        provider.dbValue()
            + " couldn't find repository \""
            + repo
            + "\". Public repos only — private repos are not yet supported.",
        Map.of());
  }

  public static GitBranchesException rateLimited(GitProvider provider, Instant resetAt) {
    return new GitBranchesException(
        HttpStatus.TOO_MANY_REQUESTS,
        "git-rate-limited",
        "Git provider rate limited",
        provider.dbValue() + " rate limit exhausted; try again at " + resetAt,
        Map.of("provider", provider.dbValue(), "resetAt", resetAt.toString()));
  }

  /** {@code reason} is one of the git client's fixed codes, never transport text. */
  public static GitBranchesException upstream(GitProvider provider, String reason) {
    return new GitBranchesException(
        HttpStatus.BAD_GATEWAY,
        "git-upstream",
        "Git upstream error",
        provider.dbValue() + " upstream error: " + reason,
        Map.of());
  }

  HttpStatus status() {
    return status;
  }

  String typeSlug() {
    return typeSlug;
  }

  String title() {
    return title;
  }

  Map<String, Object> properties() {
    return properties;
  }
}

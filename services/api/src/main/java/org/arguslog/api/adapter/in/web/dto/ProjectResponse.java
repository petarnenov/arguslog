package org.arguslog.api.adapter.in.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.arguslog.api.application.dto.ProjectStats;
import org.arguslog.api.domain.Project;
import org.jspecify.annotations.Nullable;

/*
 * Wire shape for one project. {@code stats} is populated on the list endpoint (where the dashboard
 * renders a project-card with counts + sparkline) and left {@code null} on the single-project
 * lookup paths that don't need to pay the aggregation cost.
 *
 * <p>{@code gitProvider} is the short slug ({@code "github"} | {@code "gitlab"}) — both Git fields
 * are either both populated or both {@code null}.
 */
public record ProjectResponse(
    long id,
    long orgId,
    String slug,
    String name,
    String platform,
    String gitProvider,
    String gitRepo,
    Instant createdAt,
    Stats stats) {

  public static ProjectResponse from(Project p) {
    return new ProjectResponse(
        p.id(),
        p.orgId(),
        p.slug(),
        p.name(),
        p.platform(),
        p.gitProvider() == null ? null : p.gitProvider().dbValue(),
        p.gitRepo(),
        p.createdAt(),
        null);
  }

  public static ProjectResponse from(Project p, ProjectStats stats) {
    return new ProjectResponse(
        p.id(),
        p.orgId(),
        p.slug(),
        p.name(),
        p.platform(),
        p.gitProvider() == null ? null : p.gitProvider().dbValue(),
        p.gitRepo(),
        p.createdAt(),
        Stats.from(stats));
  }

  // The wire shape of ProjectStats: the published schema names live here, not in the application.
  @Schema(name = "ProjectStats")
  public record Stats(
      int unresolvedIssueCount,
      long events24h,
      long events7d,
      Instant lastEventAt,
      List<Day> eventsByDay) {

    static @Nullable Stats from(@Nullable ProjectStats stats) {
      if (stats == null) return null;
      return new Stats(
          stats.unresolvedIssueCount(),
          stats.events24h(),
          stats.events7d(),
          stats.lastEventAt(),
          stats.eventsByDay().stream().map(d -> new Day(d.day(), d.count())).toList());
    }
  }

  @Schema(name = "DailyEventBucket")
  public record Day(LocalDate day, long count) {}
}

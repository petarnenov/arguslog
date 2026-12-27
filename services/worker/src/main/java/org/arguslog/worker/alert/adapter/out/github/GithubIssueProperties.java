package org.arguslog.worker.alert.adapter.out.github;

import io.micronaut.context.annotation.ConfigurationProperties;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * HTTP-timeout knob for the {@link GithubIssueAlertDispatcher}. The target URL + auth token live
 * per-destination in {@code alert_destinations.config_encrypted} — global config only owns the
 * timeout (5 s default matches the other dispatchers).
 */
@ConfigurationProperties("arguslog.alerts.github-issue")
public record GithubIssueProperties(@Nullable String apiBaseUrl, @Nullable Duration timeout) {

  public GithubIssueProperties {
    if (apiBaseUrl == null || apiBaseUrl.isBlank()) apiBaseUrl = "https://api.github.com";
    if (timeout == null) timeout = Duration.ofSeconds(10);
  }
}

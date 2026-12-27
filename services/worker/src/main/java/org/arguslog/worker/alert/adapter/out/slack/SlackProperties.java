package org.arguslog.worker.alert.adapter.out.slack;

import io.micronaut.context.annotation.ConfigurationProperties;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Slack only needs a HTTP timeout — the actual webhook URL is per-destination, stored encrypted in
 * {@code alert_destinations.config_encrypted}. The dashboard base url that the "Open in Arguslog"
 * deep-link uses comes from the shared {@link
 * org.arguslog.worker.alert.adapter.out.AlertsProperties}.
 */
@ConfigurationProperties("arguslog.alerts.slack")
public record SlackProperties(@Nullable Duration timeout) {

  public SlackProperties {
    if (timeout == null) timeout = Duration.ofSeconds(5);
  }
}

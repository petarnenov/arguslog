package org.arguslog.worker.alert.adapter.out.email;

import io.micronaut.context.annotation.ConfigurationProperties;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Resend HTTP API config. {@code apiKey} blank → email dispatch logs-and-drops at runtime; we
 * intentionally do not crash boot so worker can keep delivering Telegram/Slack/webhook even when
 * email isn't yet provisioned.
 *
 * <p>The dashboard base url that the "Open in Arguslog" deep-link uses comes from the shared {@link
 * org.arguslog.worker.alert.adapter.out.AlertsProperties}.
 */
@ConfigurationProperties("arguslog.alerts.email")
public record EmailProperties(
    @Nullable String apiBaseUrl,
    @Nullable String apiKey,
    @Nullable String from,
    @Nullable Duration timeout) {

  public EmailProperties {
    if (apiBaseUrl == null || apiBaseUrl.isBlank()) apiBaseUrl = "https://api.resend.com";
    if (from == null || from.isBlank()) from = "alerts@arguslog.local";
    if (timeout == null) timeout = Duration.ofSeconds(5);
  }

  public boolean configured() {
    return apiKey != null && !apiKey.isBlank();
  }
}

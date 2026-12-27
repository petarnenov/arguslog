package org.arguslog.worker.alert.adapter.out.webhook;

import io.micronaut.context.annotation.ConfigurationProperties;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Webhook dispatcher needs only a HTTP timeout — the destination URL is per-destination, stored
 * encrypted in {@code alert_destinations.config_encrypted}. The dashboard base url that the
 * outgoing payload embeds for the "Open in Arguslog" deep-link comes from the shared {@link
 * org.arguslog.worker.alert.adapter.out.AlertsProperties}.
 */
@ConfigurationProperties("arguslog.alerts.webhook")
public record WebhookProperties(@Nullable Duration timeout) {

  public WebhookProperties {
    if (timeout == null) timeout = Duration.ofSeconds(5);
  }
}

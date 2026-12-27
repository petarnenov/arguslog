package org.arguslog.operations.selfmonitoring;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;
import org.jspecify.annotations.Nullable;

/** The `arguslog.*` options of the Java SDK, under the names its Spring starter exposes them. */
@ConfigurationProperties("arguslog")
public record ArguslogSettings(
    @Nullable String dsn,
    @Nullable String environment,
    @Nullable String release,
    @Bindable(defaultValue = "1.0") double sampleRate,
    @Bindable(defaultValue = "256") int maxQueueSize,
    @Bindable(defaultValue = "true") boolean enabled,
    @Bindable(defaultValue = "false") boolean debug,
    @Bindable(defaultValue = "true") boolean scrubbing) {}

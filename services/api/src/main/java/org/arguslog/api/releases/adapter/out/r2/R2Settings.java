package org.arguslog.api.releases.adapter.out.r2;

import io.micronaut.context.annotation.ConfigurationProperties;
import org.jspecify.annotations.Nullable;

// arguslog.r2.*. uploadEndpoint is the address clients upload to when it differs from the one the
// api itself reaches storage under.
@ConfigurationProperties("arguslog.r2")
record R2Settings(
    @Nullable String endpoint,
    @Nullable String bucket,
    @Nullable String accessKey,
    @Nullable String secretKey,
    @Nullable String uploadEndpoint) {}

package org.arguslog.api.auth.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/*
 * Wire format for {@code POST /api/v1/me/tokens}. {@code expiresAt} is optional. {@code scopes} is
 * the list of wire scope names ({@code "releases:write"}, {@code "alerts:read"}, …); when omitted
 * or empty the token is implicit-all (every scope) for backward compat.
 */
public record PatRequest(
    @Nullable String name,
    @JsonProperty("expiresAt") @Nullable Instant expiresAt,
    @JsonProperty("scopes") @Nullable List<String> scopes) {}

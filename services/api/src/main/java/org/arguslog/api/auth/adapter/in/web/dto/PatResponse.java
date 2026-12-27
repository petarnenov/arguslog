package org.arguslog.api.auth.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import org.arguslog.api.auth.domain.PersonalAccessToken;
import org.arguslog.api.security.domain.PatScope;
import org.jspecify.annotations.Nullable;

/*
 * Read-side projection. {@code token} is populated only on the create response — list / get
 * responses omit it because the server cannot recover the plaintext from the argon2 hash.
 *
 * <p>{@code scopes} is the wire-form list ({@code "releases:write"}, …) of scopes the token
 * carries. {@code null} on the wire means "all scopes" (implicit-all, used by tokens minted before
 * V12).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PatResponse(
    long id,
    @Nullable String name,
    @Nullable String prefix,
    @Nullable String token,
    @JsonProperty("expiresAt") @Nullable Instant expiresAt,
    @JsonProperty("lastUsedAt") @Nullable Instant lastUsedAt,
    @JsonProperty("createdAt") @Nullable Instant createdAt,
    @JsonProperty("scopes") @Nullable List<String> scopes) {

  public static PatResponse from(PersonalAccessToken t) {
    return new PatResponse(
        t.id(),
        t.name(),
        t.prefix(),
        null,
        t.expiresAt(),
        t.lastUsedAt(),
        t.createdAt(),
        scopesWire(t));
  }

  public static PatResponse fromIssued(PersonalAccessToken t, String plaintext) {
    return new PatResponse(
        t.id(),
        t.name(),
        t.prefix(),
        plaintext,
        t.expiresAt(),
        t.lastUsedAt(),
        t.createdAt(),
        scopesWire(t));
  }

  private static @Nullable List<String> scopesWire(PersonalAccessToken t) {
    return t.scopes() == null ? null : t.scopes().stream().map(PatScope::wire).sorted().toList();
  }
}

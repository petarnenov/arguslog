package org.arguslog.api.characterisation.support;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** A running api with its own database and token issuer. */
public final class ApiService implements AutoCloseable {

  private final Database database = Containers.newDatabase();
  private final TestIssuer issuer = new TestIssuer();
  private final ServiceLauncher launcher = new MicronautApiLauncher();
  private final String slackSigningSecret = randomSecret();
  private final URI baseUrl;

  private ApiService(Map<String, String> overrides) {
    Map<String, String> settings = new LinkedHashMap<>();
    settings.put("PORT", "0");
    settings.put("DATABASE_URL", database.url());
    settings.put("DATABASE_USER", database.user());
    settings.put("DATABASE_PASSWORD", database.password());
    settings.put("REDIS_URL", Containers.redisUrl());
    settings.put("KEYCLOAK_ISSUER", issuer.uri());
    settings.put("CORS_ORIGINS", "http://dashboard.test,http://landing.test");
    settings.put("INGEST_PUBLIC_HOST", "http://ingest.test");
    settings.put("DASHBOARD_BASE_URL", "http://dashboard.test");
    settings.put("ARGUSLOG_PLATFORM_ADMINS", "admin@example.test");
    settings.put("ARGUSLOG_ALERTS_SECRET_KEY", randomSecret());
    settings.put("ARGUSLOG_DSN", "");
    settings.put("RESEND_API_KEY", "");
    settings.put("SLACK_SIGNING_SECRET", slackSigningSecret);
    settings.put("RATELIMIT_DEFAULT_TOKENS", "100000");
    settings.put("RATELIMIT_STRICT_TOKENS", "100000");
    settings.put("GIT_SHA", "characterisation-sha");
    settings.putAll(overrides);
    baseUrl = launcher.start(settings);
  }

  public static ApiService start() {
    return new ApiService(Map.of());
  }

  public static ApiService start(Map<String, String> overrides) {
    return new ApiService(overrides);
  }

  public Database database() {
    return database;
  }

  public TestIssuer issuer() {
    return issuer;
  }

  public String slackSigningSecret() {
    return slackSigningSecret;
  }

  public Http anonymous() {
    return Http.to(baseUrl);
  }

  public Http as(Person person) {
    return anonymous().bearer(issuer.token(person.id(), person.email(), person.name()));
  }

  /** Inserts a user row; the token the person presents carries the same subject. */
  public Person person(String name) {
    Person person = new Person(UUID.randomUUID(), name + "@example.test", name);
    database.execute(
        "INSERT INTO users (id, email, display_name) VALUES (?, ?, ?)",
        person.id(),
        person.email(),
        person.name());
    return person;
  }

  @Override
  public void close() {
    launcher.close();
    issuer.close();
  }

  private static String randomSecret() {
    byte[] bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return new String(Base64.getEncoder().encode(bytes), StandardCharsets.US_ASCII);
  }
}

package org.arguslog.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.arguslog.api.adapter.out.git.GitPublicProperties;
import org.arguslog.api.admin.config.PlatformAdminProperties;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.releases.application.port.SourceMapStorage;
import org.arguslog.api.testsupport.ApiWebServer;
import org.arguslog.crypto.AesGcmSecretCipher;
import org.arguslog.crypto.SecretCipher;
import org.junit.jupiter.api.Test;

/** The environment variables operators set reach the beans that use them. */
class EnvironmentBindingTest {

  @Test
  void corsOriginsMayHaveSpacesAfterTheirCommas() {
    try (ApiWebServer api =
        ApiWebServer.start(
            Map.of("CORS_ORIGINS", "http://one.example.test, http://two.example.test"))) {
      for (String origin : List.of("http://one.example.test", "http://two.example.test")) {
        assertThat(preflight(api, origin).header("access-control-allow-origin")).isEqualTo(origin);
      }
      assertThat(preflight(api, "http://three.example.test").status()).isEqualTo(403);
    }
  }

  @Test
  void alertsSecretKeyIsTheCipherKey() {
    byte[] key = new byte[32];
    new SecureRandom().nextBytes(key);
    String encoded = Base64.getEncoder().encodeToString(key);

    try (ApiWebServer api = ApiWebServer.start(Map.of("ARGUSLOG_ALERTS_SECRET_KEY", encoded))) {
      assertEncryptsWith(api, encoded);
    }
  }

  @Test
  void withoutAnAlertsSecretKeyTheDevelopmentKeyIsUsed() {
    try (ApiWebServer api = ApiWebServer.start()) {
      assertEncryptsWith(api, "");
    }
  }

  @Test
  void dashboardBaseUrlReachesEveryFeatureThatLinksToTheDashboard() {
    try (ApiWebServer api =
        ApiWebServer.start(Map.of("DASHBOARD_BASE_URL", "https://dash.example.test"))) {
      var environment = api.bean(ApplicationContext.class).getEnvironment();
      for (String feature : List.of("stripe", "nowpayments", "invites.email", "slack.oauth")) {
        assertThat(
                environment.getProperty(
                    "arguslog." + feature + ".dashboard-base-url", String.class))
            .as(feature)
            .contains("https://dash.example.test");
      }
    }
  }

  @Test
  void nowPaymentsCallbackDefaultsToTheLocalApi() {
    try (ApiWebServer api = ApiWebServer.start()) {
      assertThat(
              api.bean(ApplicationContext.class)
                  .getEnvironment()
                  .getProperty("arguslog.nowpayments.ipn-callback-url", String.class))
          .contains("http://localhost:8081/api/v1/webhooks/nowpayments");
    }
  }

  @Test
  void selfMonitoringVariablesBindToTheSdkProperties() {
    try (ApiWebServer api =
        ApiWebServer.start(
            Map.of(
                "ARGUSLOG_ENVIRONMENT", "qa",
                "ARGUSLOG_RELEASE", "9.9.9",
                "ARGUSLOG_ENABLED", "false"))) {
      var environment = api.bean(ApplicationContext.class).getEnvironment();
      assertThat(environment.getProperty("arguslog.environment", String.class)).contains("qa");
      assertThat(environment.getProperty("arguslog.release", String.class)).contains("9.9.9");
      assertThat(environment.getProperty("arguslog.enabled", String.class)).contains("false");
    }
  }

  @Test
  void platformAdminsComeFromACommaSeparatedList() {
    try (ApiWebServer api =
        ApiWebServer.start(
            Map.of("ARGUSLOG_PLATFORM_ADMINS", "First@example.test, second@example.test"))) {
      assertThat(api.bean(PlatformAdminProperties.class).normalizedEmails())
          .containsExactlyInAnyOrder("first@example.test", "second@example.test");
    }
  }

  @Test
  void gitProviderSettingsCanBeOverridden() {
    try (ApiWebServer api =
        ApiWebServer.start(
            Map.of(
                "ARGUSLOG_GIT_PUBLIC_GITHUBAPIBASEURL", "http://github.example.test",
                "ARGUSLOG_GIT_PUBLIC_GITLABAPIBASEURL", "http://gitlab.example.test",
                "ARGUSLOG_GIT_PUBLIC_TIMEOUT", "2s",
                "ARGUSLOG_GIT_PUBLIC_CACHETTL", "10s"))) {
      assertThat(api.bean(GitPublicProperties.class))
          .isEqualTo(
              new GitPublicProperties(
                  "http://github.example.test",
                  "http://gitlab.example.test",
                  Duration.ofSeconds(2),
                  Duration.ofSeconds(10)));
    }
  }

  @Test
  void gitProviderSettingsDefaultToThePublicHosts() {
    try (ApiWebServer api = ApiWebServer.start()) {
      assertThat(api.bean(GitPublicProperties.class))
          .isEqualTo(
              new GitPublicProperties(
                  "https://api.github.com",
                  "https://gitlab.com/api/v4",
                  Duration.ofSeconds(5),
                  Duration.ofSeconds(60)));
    }
  }

  @Test
  void uploadUrlsAreSignedForTheUploadEndpoint() {
    assertThat(
            uploadHost(
                Map.of(
                    "R2_ENDPOINT", "http://storage.example.test:9000",
                    "R2_UPLOAD_ENDPOINT", "http://uploads.example.test:9100")))
        .isEqualTo("uploads.example.test:9100");
  }

  @Test
  void blankUploadEndpointFallsBackToTheStorageEndpoint() {
    assertThat(
            uploadHost(
                Map.of(
                    "R2_ENDPOINT", "http://storage.example.test:9000", "R2_UPLOAD_ENDPOINT", "")))
        .isEqualTo("storage.example.test:9000");
  }

  @Test
  void unsetUploadEndpointFallsBackToTheStorageEndpoint() {
    assertThat(uploadHost(Map.of("R2_ENDPOINT", "http://storage.example.test:9000")))
        .isEqualTo("storage.example.test:9000");
  }

  private static String uploadHost(Map<String, String> environment) {
    try (ApiWebServer api = ApiWebServer.start(environment)) {
      return api.bean(SourceMapStorage.class)
          .presignPut("maps/app.js.map", 10, Duration.ofMinutes(5))
          .getAuthority();
    }
  }

  private static void assertEncryptsWith(ApiWebServer api, String base64Key) {
    byte[] plaintext = "destination secret".getBytes(StandardCharsets.UTF_8);
    byte[] encrypted = api.bean(SecretCipher.class).encrypt(plaintext);

    assertThat(new AesGcmSecretCipher(base64Key).decrypt(encrypted)).isEqualTo(plaintext);
  }

  private static Reply preflight(ApiWebServer api, String origin) {
    return api.anonymous()
        .header("Origin", origin)
        .header("Access-Control-Request-Method", "GET")
        .send("OPTIONS", "/api/v1/me", null);
  }
}

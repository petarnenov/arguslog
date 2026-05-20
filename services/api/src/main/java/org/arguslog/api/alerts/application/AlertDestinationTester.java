package org.arguslog.api.alerts.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.email.InviteEmailProperties;
import org.springframework.stereotype.Service;

/**
 * Sends a small "this is a test" message via an alert destination's wire format, so the operator
 * can verify (channel correctly bound, token valid, webhook reachable) without firing a real rule.
 *
 * <p>Each kind uses the same HTTP shape the worker dispatcher would use at fire time — a green
 * response here means a real alert will also land. Kinds whose side-effect would be too costly to
 * preview (creating a real GitHub issue) or that require infrastructure the api process doesn't own
 * (Resend creds for {@code email}) raise {@link UnsupportedKindException} and the caller surfaces a
 * hint to the operator.
 */
@Service
public class AlertDestinationTester {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final String TEST_TEXT =
      ":wave: Arguslog test message — if you see this, alert delivery to this destination is working.";

  private final ObjectMapper mapper;
  private final HttpClient http;
  private final InviteEmailProperties emailProps;

  public AlertDestinationTester(ObjectMapper mapper, InviteEmailProperties emailProps) {
    this.mapper = mapper;
    this.emailProps = emailProps;
    this.http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
  }

  public Result sendTest(AlertDestination destination) {
    JsonNode config = parseConfig(destination);
    return switch (destination.kind()) {
      case SLACK -> testSlack(config);
      case WEBHOOK -> testWebhook(config);
      case TELEGRAM -> testTelegram(config);
      case EMAIL -> testEmail(config);
      case GITHUB_ISSUE -> testGithubIssue(config);
    };
  }

  private Result testSlack(JsonNode config) {
    String webhookUrl = requireString(config, "webhookUrl", "slack");
    String body = encode(payload -> payload.put("text", TEST_TEXT));
    HttpResponse<String> resp = post(webhookUrl, "application/json", body);
    if (resp.statusCode() / 100 != 2) {
      throw new TestFailedException(
          "Slack returned HTTP " + resp.statusCode() + ": " + truncate(resp.body()));
    }
    return new Result(true, "Slack");
  }

  private Result testWebhook(JsonNode config) {
    String url = requireString(config, "url", "webhook");
    String body =
        encode(
            payload -> {
              payload.put("test", true);
              payload.put("message", TEST_TEXT);
              payload.put("source", "https://arguslog.org/docs/alerts/webhook#test-payload");
            });
    HttpResponse<String> resp = post(url, "application/json", body);
    if (resp.statusCode() / 100 != 2) {
      throw new TestFailedException(
          "Webhook returned HTTP " + resp.statusCode() + ": " + truncate(resp.body()));
    }
    return new Result(true, url);
  }

  private Result testTelegram(JsonNode config) {
    String botToken = requireString(config, "botToken", "telegram");
    String chatId = requireString(config, "chatId", "telegram");
    // Telegram's bot API takes the token in the URL path and the message via query string or
    // form body. URL-encode the chatId+text to handle channel IDs and any unicode in the body.
    String form =
        "chat_id="
            + URLEncoder.encode(chatId, StandardCharsets.UTF_8)
            + "&text="
            + URLEncoder.encode(TEST_TEXT, StandardCharsets.UTF_8);
    HttpResponse<String> resp =
        post(
            "https://api.telegram.org/bot" + botToken + "/sendMessage",
            "application/x-www-form-urlencoded",
            form);
    if (resp.statusCode() / 100 != 2) {
      throw new TestFailedException(
          "Telegram returned HTTP " + resp.statusCode() + ": " + truncate(resp.body()));
    }
    // Telegram returns {"ok":true,...} even with 200; double-check the field so a webhook
    // pretending to be Telegram doesn't fool us into a green check.
    try {
      JsonNode parsed = mapper.readTree(resp.body());
      if (!parsed.path("ok").asBoolean(false)) {
        throw new TestFailedException(
            "Telegram returned ok=false: " + truncate(parsed.path("description").asText("")));
      }
    } catch (IOException e) {
      throw new TestFailedException("Telegram returned non-JSON body: " + truncate(resp.body()));
    }
    return new Result(true, "chat " + chatId);
  }

  private Result testEmail(JsonNode config) {
    JsonNode to = config.path("to");
    if (!to.isArray() || to.isEmpty()) {
      throw new TestFailedException(
          "email destination is missing required config field 'to' (list of recipients)");
    }
    if (!emailProps.configured()) {
      // The Resend client lives on the api side already (it's the invite-email sender). Without
      // an API key we can't send anything — raise an unsupported error rather than silently
      // logging like the production sender does, so the dashboard surfaces the misconfig.
      throw new UnsupportedKindException(
          "Email test cannot run — set arguslog.invites.email.api-key (RESEND_API_KEY) "
              + "on the api so test sends can hit Resend.");
    }
    String firstRecipient = to.get(0).asText("");
    if (firstRecipient.isBlank()) {
      throw new TestFailedException("first recipient in email.to is empty");
    }
    String body =
        encode(
            payload -> {
              payload.put("from", emailProps.from());
              payload.putArray("to").add(firstRecipient);
              payload.put("subject", "Arguslog test alert");
              payload.put(
                  "text",
                  "This is a test message from Arguslog. If you see this, real alerts will "
                      + "reach this inbox too.\n");
            });
    HttpRequest req =
        HttpRequest.newBuilder(URI.create(emailProps.apiBaseUrl() + "/emails"))
            .timeout(TIMEOUT)
            .header("Authorization", "Bearer " + emailProps.apiKey())
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    HttpResponse<String> resp;
    try {
      resp = http.send(req, HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new TestFailedException("network error talking to Resend: " + e.getMessage());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new TestFailedException("interrupted while waiting for Resend");
    }
    if (resp.statusCode() / 100 != 2) {
      throw new TestFailedException(
          "Resend returned HTTP " + resp.statusCode() + ": " + truncate(resp.body()));
    }
    return new Result(true, firstRecipient);
  }

  /**
   * Test GitHub Issue destinations by verifying the bot can read the repo metadata, not by creating
   * an actual issue. A real POST would litter the repo with "test" entries on every dashboard
   * click; this hits {@code GET /repos/{owner}/{repo}} which only confirms the token + scopes work
   * end-to-end.
   */
  private Result testGithubIssue(JsonNode config) {
    String owner = requireString(config, "owner", "github_issue");
    String repo = requireString(config, "repo", "github_issue");
    String token = requireString(config, "token", "github_issue");
    HttpRequest req =
        HttpRequest.newBuilder(URI.create("https://api.github.com/repos/" + owner + "/" + repo))
            .timeout(TIMEOUT)
            .header("Authorization", "Bearer " + token)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .GET()
            .build();
    HttpResponse<String> resp;
    try {
      resp = http.send(req, HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new TestFailedException("network error talking to GitHub: " + e.getMessage());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new TestFailedException("interrupted while waiting for GitHub");
    }
    if (resp.statusCode() == 401) {
      throw new TestFailedException("GitHub returned 401 — token is invalid or expired");
    }
    if (resp.statusCode() == 404) {
      throw new TestFailedException(
          "GitHub returned 404 — token can't see "
              + owner
              + "/"
              + repo
              + " (repo missing, or "
              + "fine-grained PAT not scoped to it)");
    }
    if (resp.statusCode() / 100 != 2) {
      throw new TestFailedException(
          "GitHub returned HTTP " + resp.statusCode() + ": " + truncate(resp.body()));
    }
    // Returned target hints at the test boundary — operator should know we DIDN'T create an
    // issue, just verified credentials.
    return new Result(true, owner + "/" + repo + " (auth verified, no issue created)");
  }

  private HttpResponse<String> post(String url, String contentType, String body) {
    HttpRequest req =
        HttpRequest.newBuilder(URI.create(url))
            .timeout(TIMEOUT)
            .header("Content-Type", contentType)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    try {
      return http.send(req, HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new TestFailedException("network error: " + e.getMessage());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new TestFailedException("interrupted while waiting for response");
    }
  }

  private JsonNode parseConfig(AlertDestination destination) {
    try {
      return mapper.readTree(destination.configJson());
    } catch (IOException e) {
      throw new TestFailedException(
          "destination " + destination.id() + " config is not valid JSON: " + e.getMessage());
    }
  }

  private String encode(java.util.function.Consumer<ObjectNode> builder) {
    ObjectNode node = mapper.createObjectNode();
    builder.accept(node);
    try {
      return mapper.writeValueAsString(node);
    } catch (JsonProcessingException e) {
      throw new TestFailedException("could not encode test payload: " + e.getMessage());
    }
  }

  private static String requireString(JsonNode config, String field, String kind) {
    JsonNode node = config.path(field);
    if (!node.isTextual() || node.asText().isBlank()) {
      throw new TestFailedException(
          kind + " destination is missing required config field '" + field + "'");
    }
    return node.asText();
  }

  private static String truncate(String s) {
    if (s == null) return "";
    String trimmed = s.trim();
    return trimmed.length() <= 200 ? trimmed : trimmed.substring(0, 200) + "…";
  }

  /** Successful send — carries a small description of where the message landed. */
  public record Result(boolean ok, String target) {}

  /** The destination kind has no test path. Surface as 422 with the message as the hint. */
  public static class UnsupportedKindException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public UnsupportedKindException(String message) {
      super(message);
    }
  }

  /** The test attempt reached the upstream service but it rejected the post / errored out. */
  public static class TestFailedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public TestFailedException(String message) {
      super(message);
    }
  }
}

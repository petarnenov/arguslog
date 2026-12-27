package org.arguslog.api.slack.adapter.in.web;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.arguslog.api.slack.adapter.in.web.dto.SlackCommandResponse;
import org.arguslog.api.slack.application.SlackCommand;
import org.arguslog.api.slack.application.SlackCommandDispatcher;

/* Slash commands. SlackSignatureFilter authenticates the request before it reaches this class. */
@Requires(property = "arguslog.slack.enabled", value = "true", defaultValue = "true")
@Controller("/api/v1/slack")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "slack-controller")
class SlackController {

  private final SlackCommandDispatcher dispatcher;

  SlackController(SlackCommandDispatcher dispatcher) {
    this.dispatcher = dispatcher;
  }

  @Post("/commands")
  @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "commands")
  @ApiResponse(responseCode = "200", description = "OK")
  HttpResponse<SlackCommandResponse> commands(HttpRequest<?> request) {
    Optional<String> body = SlackSignatureFilter.verifiedBody(request);
    if (body.isEmpty()) {
      return HttpResponse.unauthorized();
    }

    Map<String, String> form = parseFormUrlencoded(body.get());
    SlackCommand command =
        new SlackCommand(
            form.getOrDefault("team_id", ""),
            form.getOrDefault("team_domain", ""),
            form.getOrDefault("channel_id", ""),
            form.getOrDefault("user_id", ""),
            form.getOrDefault("command", ""),
            form.getOrDefault("text", ""),
            form.getOrDefault("response_url", ""));

    return HttpResponse.ok(SlackCommandResponse.from(dispatcher.dispatch(command)));
  }

  /*
   * Tiny form-urlencoded parser: it reads exactly the bytes the signature
   * filter verified.
   */
  private static Map<String, String> parseFormUrlencoded(String body) {
    Map<String, String> out = new HashMap<>();
    if (body == null || body.isEmpty()) return out;
    for (String pair : body.split("&")) {
      int eq = pair.indexOf('=');
      if (eq < 0) continue;
      String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
      String val = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
      out.put(key, val);
    }
    return out;
  }
}

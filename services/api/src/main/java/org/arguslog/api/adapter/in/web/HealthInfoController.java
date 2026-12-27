package org.arguslog.api.adapter.in.web;

import io.micronaut.context.annotation.Value;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;

@Controller
@Tag(name = "health-info-controller")
class HealthInfoController {

  private final String gitSha;

  HealthInfoController(@Value("${GIT_SHA:unknown}") String gitSha) {
    this.gitSha = gitSha;
  }

  @Get("/api/v1/info")
  @Operation(operationId = "info")
  @ApiResponse(
      responseCode = "200",
      description = "OK",
      content =
          @Content(
              mediaType = MediaType.ALL,
              schema =
                  @Schema(
                      type = "object",
                      additionalProperties =
                          Schema.AdditionalPropertiesValue.USE_ADDITIONAL_PROPERTIES_ANNOTATION,
                      additionalPropertiesSchema = String.class)))
  Map<String, String> info() {
    return Map.of(
        "name", "arguslog-api",
        "version", "0.0.1-SNAPSHOT",
        "gitSha", gitSha);
  }
}

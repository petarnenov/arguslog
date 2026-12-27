package org.arguslog.api.adapter.in.web;

import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.arguslog.api.adapter.in.web.dto.PlatformResponse;
import org.arguslog.api.application.PlatformUseCase;

// Public catalog of supported SDK platforms: the project-create dropdown and the MCP tools consume
// the same shape, and the list is non-sensitive, so the route is anonymous.
@Controller("/api/v1/platforms")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "platform-controller")
class PlatformController {

  private final PlatformUseCase useCase;

  PlatformController(PlatformUseCase useCase) {
    this.useCase = useCase;
  }

  @Get
  @ExecuteOn(TaskExecutors.BLOCKING)
  @Operation(operationId = "list_11")
  @ApiResponse(responseCode = "200", description = "OK")
  List<PlatformResponse> list() {
    return useCase.list().stream().map(PlatformResponse::from).toList();
  }
}

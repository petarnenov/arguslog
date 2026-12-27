package org.arguslog.api.adapter.in.web.docs;

import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.swagger.v3.oas.annotations.Hidden;
import java.util.Optional;

/** Serves the OpenAPI document generated at build time and keeps the published UI address. */
@Hidden
@Controller
public class ApiDocumentController {

  private static final String UI_PAGE = "/swagger-ui/index.html";

  private final PublishedApiDocument apiDocument;

  ApiDocumentController(PublishedApiDocument apiDocument) {
    this.apiDocument = apiDocument;
  }

  @Get(uris = {"/swagger-ui", "/swagger-ui.html"})
  public HttpResponse<?> uiEntryPoint() {
    return HttpResponse.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, UI_PAGE);
  }

  /** The second path is the one the generated Swagger UI page loads. */
  @Get(
      uris = {"/v3/api-docs", "/swagger/openapi.json"},
      produces = MediaType.APPLICATION_JSON)
  @ExecuteOn(TaskExecutors.BLOCKING)
  public Optional<byte[]> document() {
    return apiDocument.read();
  }
}

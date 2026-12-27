package org.arguslog.ingest;

import io.micronaut.runtime.Micronaut;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;

@OpenAPIDefinition(info = @Info(title = "OpenAPI definition", version = "v0"))
public class IngestApplication {

  public static void main(String[] args) {
    Micronaut.run(IngestApplication.class, args);
  }
}

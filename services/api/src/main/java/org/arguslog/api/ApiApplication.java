package org.arguslog.api;

import io.micronaut.runtime.Micronaut;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.servers.Server;

@OpenAPIDefinition(
    info = @Info(title = "OpenAPI definition", version = "v0"),
    servers = @Server(url = "http://localhost", description = "Generated server url"))
public class ApiApplication {

  public static void main(String[] args) {
    Micronaut.run(ApiApplication.class, args);
  }
}

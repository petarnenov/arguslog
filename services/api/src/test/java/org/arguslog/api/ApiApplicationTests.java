package org.arguslog.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.Test;

class ApiApplicationTests {

  @Test
  void contextLoadsAndServesLiveness() {
    try (ApiWebServer api = ApiWebServer.start()) {
      assertThat(api.anonymous().get("/actuator/health/liveness").status()).isEqualTo(200);
    }
  }
}

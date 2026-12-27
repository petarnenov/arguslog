package org.arguslog.api.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.List;
import org.arguslog.api.application.PlatformUseCase;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.domain.Platform;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PlatformControllerTest {

  private static final String ROUTE = "/api/v1/platforms";

  private static ApiWebServer api;
  private static PlatformUseCase platforms;

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(PlatformUseCase.class);
    platforms = api.mock(PlatformUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
  }

  @Test
  void listReturnsCatalogInOrder() {
    when(platforms.list())
        .thenReturn(
            List.of(
                new Platform(
                    "javascript", "JavaScript / Browser", "@arguslog/sdk-browser", "1.0.0", 10),
                new Platform("react", "React", "@arguslog/sdk-react", "1.0.0", 20)));

    Reply reply = api.anonymous().get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects())
        .extracting(row -> row.get("slug"))
        .containsExactly("javascript", "react");
    assertThat(reply.objects().get(0))
        .containsEntry("name", "JavaScript / Browser")
        .containsEntry("sdkPackage", "@arguslog/sdk-browser")
        .containsEntry("sdkVersion", "1.0.0");
  }

  @Test
  void emptyCatalogReturnsEmptyArray() {
    when(platforms.list()).thenReturn(List.of());

    Reply reply = api.anonymous().get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects()).isEmpty();
  }
}

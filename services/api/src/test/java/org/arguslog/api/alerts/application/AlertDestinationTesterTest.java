package org.arguslog.api.alerts.application;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.time.Instant;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.alerts.domain.DestinationKind;
import org.arguslog.api.email.InviteEmailProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class AlertDestinationTesterTest {

  private static final String HOOK_PATH = "/hook";

  private WireMockServer receiver;

  @BeforeEach
  void startReceiver() {
    receiver = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
    receiver.start();
  }

  @AfterEach
  void stopReceiver() {
    receiver.stop();
  }

  @Test
  void webhookTestNamesTheProjectRepositoryAsItsSource() {
    receiver.stubFor(post(urlEqualTo(HOOK_PATH)).willReturn(ok()));
    String url = receiver.baseUrl() + HOOK_PATH;
    var tester =
        new AlertDestinationTester(
            new ObjectMapper(), new InviteEmailProperties(null, null, null, null, null));

    AlertDestinationTester.Result result = tester.sendTest(webhook(url));

    assertThat(result).isEqualTo(new AlertDestinationTester.Result(true, url));
    receiver.verify(
        postRequestedFor(urlEqualTo(HOOK_PATH))
            .withRequestBody(
                matchingJsonPath("$.source", equalTo("https://github.com/petarnenov/arguslog"))));
  }

  private static AlertDestination webhook(String url) {
    return new AlertDestination(
        1L,
        2L,
        DestinationKind.WEBHOOK,
        "Local receiver",
        "{\"url\":\"" + url + "\"}",
        Instant.parse("2026-05-01T00:00:00Z"));
  }
}

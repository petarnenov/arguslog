package org.arguslog.api.releases.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.releases.application.SourceMapArtifactUseCase;
import org.arguslog.api.releases.application.SourceMapArtifactUseCase.CreatedUpload;
import org.arguslog.api.releases.application.SourceMapArtifactUseCase.InvalidSourceMapException;
import org.arguslog.api.releases.application.SourceMapArtifactUseCase.ReleaseNotFoundException;
import org.arguslog.api.releases.domain.SourceMapArtifact;
import org.arguslog.api.security.domain.PatScope;
import org.arguslog.api.testsupport.ApiWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SourceMapArtifactControllerTest {

  private static final long PROJECT_ID = 101L;
  private static final long ORG_ID = 1L;
  private static final String SHA = "a".repeat(64);
  private static final String ROUTE = "/api/v1/projects/101/releases/7/sourcemaps";
  private static final String UNKNOWN_RELEASE_ROUTE =
      "/api/v1/projects/101/releases/999/sourcemaps";

  private static ApiWebServer api;
  private static SourceMapArtifactUseCase artifacts;

  private final Person member = ApiWebServer.person("member");

  @BeforeAll
  static void start() {
    api = ApiWebServer.start(SourceMapArtifactUseCase.class);
    artifacts = api.mock(SourceMapArtifactUseCase.class);
  }

  @AfterAll
  static void stop() {
    api.close();
  }

  @BeforeEach
  void reset() {
    api.resetMocks();
    api.ownProject(PROJECT_ID, ORG_ID);
    api.joinOrganization(member.id(), ORG_ID);
  }

  @Test
  void postReturnsArtifactPlusUploadUrl() {
    when(artifacts.create(PROJECT_ID, 7L, "dist/app.js", SHA, 1234L))
        .thenReturn(upload("dist/app.js", 1234L));

    Reply reply = api.as(member).post(ROUTE, body("dist/app.js", ",\"sizeBytes\":1234"));

    assertThat(reply.status()).isEqualTo(201);
    assertThat(reply.header("location")).isEqualTo("42");
    assertThat(reply.object())
        .containsEntry("uploadUrl", "https://r2.example/upload?sig=abc")
        .containsEntry("expiresAt", "2026-05-05T12:05:00Z");
    assertThat((Map<?, ?>) reply.object().get("artifact"))
        .extracting("id", "r2Key", "originalPath")
        .containsExactly(BigDecimal.valueOf(42), "1/101/7/dist/app.js.map", "dist/app.js");
  }

  @Test
  void aMissingSizeReachesTheUseCaseAsZero() {
    assertSizeReachesTheUseCaseAsZero("");
  }

  @Test
  void aNullSizeReachesTheUseCaseAsZero() {
    assertSizeReachesTheUseCaseAsZero(",\"sizeBytes\":null");
  }

  @Test
  void aNullBodyIsRejectedBeforeTheUseCase() {
    Reply reply = api.as(member).post(ROUTE, "null");

    assertThat(reply.status()).as(reply.body()).isEqualTo(400);
    verifyNoInteractions(artifacts);
  }

  @Test
  void invalidPayloadReturns400ProblemJson() {
    when(artifacts.create(PROJECT_ID, 7L, "", SHA, 1L))
        .thenThrow(new InvalidSourceMapException("originalPath is required"));

    Reply reply = api.as(member).post(ROUTE, body("", ",\"sizeBytes\":1"));

    Replies.assertProblem(
        reply,
        400,
        "invalid-sourcemap",
        "Invalid sourcemap upload",
        "originalPath is required",
        ROUTE);
  }

  @Test
  void missingReleaseReturns404ProblemJson() {
    when(artifacts.create(PROJECT_ID, 999L, "dist/app.js", SHA, 1L))
        .thenThrow(new ReleaseNotFoundException("release 999 not found"));

    Reply reply =
        api.as(member).post(UNKNOWN_RELEASE_ROUTE, body("dist/app.js", ",\"sizeBytes\":1"));

    assertReleaseNotFound(reply);
  }

  @Test
  void getListReturnsRowsForRelease() {
    when(artifacts.list(PROJECT_ID, 7L))
        .thenReturn(
            List.of(
                artifact(1L, "k1.map", "dist/app.js", 1L),
                artifact(2L, "k2.map", "dist/vendor.js", 2L)));

    Reply reply = api.as(member).get(ROUTE);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.objects())
        .extracting(row -> row.get("originalPath"))
        .containsExactly("dist/app.js", "dist/vendor.js");
  }

  @Test
  void listOnMissingReleaseReturns404() {
    when(artifacts.list(PROJECT_ID, 999L))
        .thenThrow(new ReleaseNotFoundException("release 999 not found"));

    Reply reply = api.as(member).get(UNKNOWN_RELEASE_ROUTE);

    assertReleaseNotFound(reply);
  }

  @Test
  void deleteReturns204() {
    when(artifacts.delete(PROJECT_ID, 7L, 42L)).thenReturn(true);

    Reply reply = api.as(member).delete(ROUTE + "/42");

    Replies.assertEmpty(reply, 204);
    verify(artifacts).delete(PROJECT_ID, 7L, 42L);
  }

  @Test
  void deleteMissingArtifactReturns404() {
    when(artifacts.delete(PROJECT_ID, 7L, 9999L)).thenReturn(false);

    Reply reply = api.as(member).delete(ROUTE + "/9999");

    Replies.assertNotFound(reply, 9999L, ROUTE + "/9999");
  }

  @Test
  void deleteWithPatLackingSourceMapsWriteIs403() {
    Reply reply = api.asToken(member.id(), PatScope.RELEASES_READ).delete(ROUTE + "/42");

    assertThat(reply.status()).isEqualTo(403);
    verifyNoInteractions(artifacts);
  }

  private void assertSizeReachesTheUseCaseAsZero(String sizeField) {
    when(artifacts.create(PROJECT_ID, 7L, "dist/app.js", SHA, 0L))
        .thenThrow(new InvalidSourceMapException("sizeBytes must be positive"));

    Reply reply = api.as(member).post(ROUTE, body("dist/app.js", sizeField));

    Replies.assertProblem(
        reply,
        400,
        "invalid-sourcemap",
        "Invalid sourcemap upload",
        "sizeBytes must be positive",
        ROUTE);
  }

  private static void assertReleaseNotFound(Reply reply) {
    Replies.assertProblem(
        reply,
        404,
        "release-not-found",
        "Release not found",
        "release 999 not found",
        UNKNOWN_RELEASE_ROUTE);
  }

  private static String body(String path, String sizeField) {
    return "{\"originalPath\":\"" + path + "\",\"sha256\":\"" + SHA + "\"" + sizeField + "}";
  }

  private static CreatedUpload upload(String path, long sizeBytes) {
    return new CreatedUpload(
        artifact(42L, "1/101/7/dist/app.js.map", path, sizeBytes),
        URI.create("https://r2.example/upload?sig=abc"),
        Instant.parse("2026-05-05T12:05:00Z"));
  }

  private static SourceMapArtifact artifact(long id, String key, String path, long sizeBytes) {
    return new SourceMapArtifact(
        id, 7L, key, path, SHA, sizeBytes, Instant.parse("2026-05-05T12:00:00Z"));
  }
}

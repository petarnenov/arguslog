package org.arguslog.api.releases.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import org.arguslog.api.releases.domain.ReleaseInput;

// Wire format for creating / updating a release. version is required + trimmed; every other field
// describes the deploy (timestamp, git provenance, stage, changelog notes) and is optional.
// Length validation runs in ReleaseService.
public record ReleaseRequest(
    String version,
    @JsonProperty("releasedAt") Instant releasedAt,
    @JsonProperty("gitSha") String gitSha,
    @JsonProperty("gitRef") String gitRef,
    @JsonProperty("deployStage") String deployStage,
    String changelog) {

  public ReleaseInput toInput() {
    return new ReleaseInput(version, releasedAt, gitSha, gitRef, deployStage, changelog);
  }
}

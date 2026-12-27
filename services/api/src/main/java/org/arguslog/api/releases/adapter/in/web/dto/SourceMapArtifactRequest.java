package org.arguslog.api.releases.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

// Wire format for requesting an upload slot. sha256 is 64 lowercase hex chars.
public record SourceMapArtifactRequest(
    @JsonProperty("originalPath") String originalPath,
    String sha256,
    @JsonProperty("sizeBytes") @JsonSetter(nulls = Nulls.AS_EMPTY) long sizeBytes) {}

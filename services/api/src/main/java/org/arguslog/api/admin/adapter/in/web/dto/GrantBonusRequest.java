package org.arguslog.api.admin.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

// Body of the tier grant request.
public record GrantBonusRequest(
    @JsonProperty("tier") String tier,
    @JsonProperty("months") @JsonSetter(nulls = Nulls.AS_EMPTY) int months,
    @JsonProperty("reason") String reason) {}

package org.arguslog.api.alerts.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** What an alert rule does when it matches, in the JSON shape the worker reads. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RuleActions(List<Long> destinationIds) {}

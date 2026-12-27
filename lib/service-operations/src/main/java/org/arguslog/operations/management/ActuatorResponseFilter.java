package org.arguslog.operations.management;

import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.ResponseFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.management.health.indicator.HealthResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Keeps the media type and the health body that existing monitoring already reads. */
@ServerFilter("/actuator/**")
class ActuatorResponseFilter implements Ordered {

  private static final MediaType ACTUATOR_JSON =
      new MediaType("application/vnd.spring-boot.actuator.v3+json");
  private static final String AGGREGATE_HEALTH = "/actuator/health";

  @ResponseFilter
  public void adapt(HttpRequest<?> request, MutableHttpResponse<?> response) {
    if (!isEndpointAnswer(response)) {
      return;
    }
    if (AGGREGATE_HEALTH.equals(request.getPath())
        && response.body() instanceof HealthResult health) {
      response.body(withGroups(health));
    }
    response.contentType(ACTUATOR_JSON);
  }

  /** Runs last on the way out, after the health status has been turned into the response code. */
  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 1;
  }

  private static boolean isEndpointAnswer(MutableHttpResponse<?> response) {
    HttpStatus status = response.status();
    return response.body() != null
        && (status == HttpStatus.OK || status == HttpStatus.SERVICE_UNAVAILABLE);
  }

  private static Map<String, Object> withGroups(HealthResult health) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("status", health.getStatus().getName());
    body.put("groups", List.of("liveness", "readiness"));
    return body;
  }
}

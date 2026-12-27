package org.arguslog.operations.management;

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.core.async.annotation.SingleResult;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.management.endpoint.annotation.Endpoint;
import io.micronaut.management.endpoint.annotation.Read;
import io.micronaut.management.endpoint.annotation.Selector;
import io.micronaut.management.endpoint.health.HealthEndpoint;
import io.micronaut.management.health.aggregator.HealthAggregator;
import io.micronaut.management.health.indicator.HealthCheckType;
import io.micronaut.management.health.indicator.HealthIndicator;
import io.micronaut.management.health.indicator.HealthResult;
import io.micronaut.management.health.indicator.annotation.Liveness;
import io.micronaut.management.health.indicator.annotation.Readiness;
import java.security.Principal;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;

/**
 * Keeps readiness about this instance only. By default every dependency counts towards readiness,
 * so a database or Redis outage would take all instances out of rotation at once. The aggregate
 * health still reports those dependencies.
 */
@Replaces(HealthEndpoint.class)
@Endpoint(value = HealthEndpoint.NAME, defaultSensitive = HealthEndpoint.DEFAULT_SENSITIVE)
class ReadinessScopedHealthEndpoint extends HealthEndpoint {

  private final HealthAggregator<HealthResult> aggregator;
  private final HealthIndicator[] readiness;

  ReadinessScopedHealthEndpoint(
      HealthAggregator<HealthResult> aggregator,
      HealthIndicator[] indicators,
      @Liveness HealthIndicator[] livenessIndicators,
      BeanContext beans) {
    super(aggregator, indicators, livenessIndicators);
    this.aggregator = aggregator;
    this.readiness =
        beans
            .getBeansOfType(HealthIndicator.class, Qualifiers.byStereotype(Readiness.class))
            .toArray(HealthIndicator[]::new);
  }

  @Override
  @Read
  @SingleResult
  public Publisher<HealthResult> getHealth(
      @Nullable Principal principal, @Selector HealthCheckType selector) {
    if (selector == HealthCheckType.READINESS) {
      return aggregator.aggregate(readiness, levelOfDetail(principal));
    }
    return super.getHealth(principal, selector);
  }
}

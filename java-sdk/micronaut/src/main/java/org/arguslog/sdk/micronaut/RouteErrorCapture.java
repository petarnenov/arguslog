package org.arguslog.sdk.micronaut;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.BeanContext;
import io.micronaut.context.RuntimeBeanDefinition;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.core.type.Argument;
import io.micronaut.http.server.HttpServerConfiguration;
import io.micronaut.http.server.RouteExecutor;
import io.micronaut.http.server.exceptions.response.ErrorResponseProcessor;

/**
 * Lets the route executor, which creates the response for every unhandled route error, report what
 * it passes to the error response processor.
 *
 * <p>The executor is rebuilt around a capturing processor instead of replacing the processor bean,
 * because the application may inject its own processor by its concrete class. This relies on the
 * public constructor and getters of {@link RouteExecutor}, and on the server taking the executor
 * from the bean context.
 */
final class RouteErrorCapture implements BeanCreatedEventListener<RouteExecutor> {

  // Argument.of yields the listener's raw class.
  @SuppressWarnings("rawtypes")
  static void register(ApplicationContext context) {
    RuntimeBeanDefinition<BeanCreatedEventListener> definition =
        RuntimeBeanDefinition.builder(
                Argument.of(BeanCreatedEventListener.class, RouteExecutor.class),
                RouteErrorCapture::new)
            .singleton(true)
            .build();
    context.registerBeanDefinition(definition);
  }

  @Override
  public RouteExecutor onCreated(BeanCreatedEvent<RouteExecutor> event) {
    RouteExecutor original = event.getBean();
    BeanContext context = event.getSource();
    return new RouteExecutor(
        original.getRouter(),
        context,
        original.getRequestArgumentSatisfier(),
        context.getBean(HttpServerConfiguration.class),
        capturing(original.getErrorResponseProcessor()),
        original.getExecutorSelector());
  }

  private static <T> ErrorResponseProcessor<T> capturing(ErrorResponseProcessor<T> processor) {
    return new CapturingErrorResponseProcessor<>(processor);
  }
}

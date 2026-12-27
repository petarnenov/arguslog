package org.arguslog.sdk.micronaut;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.ApplicationContextConfigurer;
import io.micronaut.core.reflect.ClassUtils;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.ArguslogOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Starts Arguslog from the {@code arguslog.*} configuration of every application context. */
public final class ArguslogContextConfigurer implements ApplicationContextConfigurer {

  private static final Logger LOG = LoggerFactory.getLogger(ArguslogContextConfigurer.class);

  private static final String HTTP_SERVER_TYPE = "io.micronaut.http.server.RouteExecutor";

  @Override
  public void configure(ApplicationContext context) {
    try {
      new ArguslogSettings(context).options().ifPresent(options -> start(options, context));
    } catch (RuntimeException failure) {
      LOG.warn(
          "Arguslog did not start, check the arguslog.* configuration ({})",
          failure.getClass().getName());
    }
  }

  private static void start(ArguslogOptions options, ApplicationContext context) {
    Arguslog.init(options);
    UnhandledErrorHooks.install();
    context.registerSingleton(DeliveryOnStop.class, new DeliveryOnStop());
    if (ClassUtils.isPresent(HTTP_SERVER_TYPE, context.getClassLoader())) {
      RouteErrorCapture.register(context);
    }
  }
}

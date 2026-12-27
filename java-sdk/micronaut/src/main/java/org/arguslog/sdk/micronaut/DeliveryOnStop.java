package org.arguslog.sdk.micronaut;

import io.micronaut.context.LifeCycle;
import io.micronaut.context.event.BeanDestroyedEvent;
import io.micronaut.context.event.BeanDestroyedEventListener;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.ArguslogClient;

/**
 * Delivers the queued events when a context stops. The client stays open, because it is shared with
 * every other context of the process.
 *
 * <p>It is a destroyed-bean listener only because Micronaut destroys those after all other
 * singletons, so the errors of their {@code @PreDestroy} methods are queued before the delivery.
 */
final class DeliveryOnStop
    implements LifeCycle<DeliveryOnStop>, BeanDestroyedEventListener<DeliveryOnStop> {

  @Override
  public boolean isRunning() {
    return true;
  }

  @Override
  public DeliveryOnStop stop() {
    deliverQueued();
    return this;
  }

  @Override
  public void onDestroyed(BeanDestroyedEvent<DeliveryOnStop> event) {}

  static void deliverQueued() {
    ArguslogClient client = Arguslog.getClient();
    if (client != null) {
      client.flush();
    }
  }
}

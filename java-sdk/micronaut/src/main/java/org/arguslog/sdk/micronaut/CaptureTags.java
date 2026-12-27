package org.arguslog.sdk.micronaut;

import io.micronaut.http.BasicHttpAttributes;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.context.ServerRequestContext;
import java.util.HashMap;
import java.util.Map;
import org.arguslog.sdk.ArguslogContext;
import org.arguslog.sdk.Level;

/** Tags that say where a failure was seen and, when there is one, for which HTTP route. */
final class CaptureTags {

  private final Map<String, String> tags = new HashMap<>();

  private CaptureTags(String integration) {
    tags.put("framework", "micronaut");
    tags.put("integration", integration);
  }

  static CaptureTags of(String integration) {
    return new CaptureTags(integration);
  }

  CaptureTags with(String name, String value) {
    tags.put(name, value);
    return this;
  }

  CaptureTags withCurrentRequest() {
    ServerRequestContext.currentRequest().ifPresent(this::withRequest);
    return this;
  }

  /** The route template, not the path: a path can carry personal data. */
  CaptureTags withRequest(HttpRequest<?> request) {
    tags.put("http.method", request.getMethodName());
    BasicHttpAttributes.getUriTemplate(request).ifPresent(route -> tags.put("http.route", route));
    return this;
  }

  ArguslogContext at(Level level) {
    return new ArguslogContext(level, Map.copyOf(tags), Map.of(), null);
  }
}

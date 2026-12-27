package org.arguslog.api.security.adapter.in.web.cors;

import io.micronaut.core.order.Ordered;

/**
 * Both run ahead of the server's CORS filter; a refused origin never reaches the preflight answer.
 */
final class CorsFilterOrder {

  static final int REFUSAL = Ordered.HIGHEST_PRECEDENCE;
  static final int PREFLIGHT = REFUSAL + 1;

  private CorsFilterOrder() {}
}

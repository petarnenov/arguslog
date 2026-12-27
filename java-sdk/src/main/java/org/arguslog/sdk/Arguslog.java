package org.arguslog.sdk;

import java.util.Objects;

/** Static-facing facade around the configured {@link ArguslogClient}. */
public final class Arguslog {

  private static volatile ArguslogClient client;

  private Arguslog() {}

  public static synchronized void init(ArguslogOptions options) {
    Objects.requireNonNull(options, "options");
    if (client != null) {
      client.close();
    }
    client = new ArguslogClient(options);
  }

  public static ArguslogClient getClient() {
    return client;
  }

  public static String captureException(Throwable error) {
    return captureException(error, null);
  }

  public static String captureException(Throwable error, ArguslogContext context) {
    ArguslogClient current = client;
    return current == null ? null : current.captureException(error, context);
  }

  /**
   * For automatic hooks: reports an error that reached no application code, once per instance even
   * when several hooks see it.
   */
  public static String captureUnhandled(Throwable error, ArguslogContext context) {
    ArguslogClient current = client;
    return current == null ? null : current.captureUnhandled(error, context);
  }

  public static String captureMessage(String message, Level level) {
    ArguslogClient current = client;
    return current == null ? null : current.captureMessage(message, level);
  }

  public static synchronized void close() {
    if (client != null) {
      client.close();
      client = null;
    }
  }
}

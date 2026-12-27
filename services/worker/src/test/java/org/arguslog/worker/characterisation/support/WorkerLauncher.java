package org.arguslog.worker.characterisation.support;

import java.util.Map;

/**
 * The only framework-specific seam. Settings use the environment variable names the worker
 * documents; the worker serves no traffic, so starting it yields no address.
 */
public interface WorkerLauncher extends AutoCloseable {

  void start(Map<String, String> settings);

  /** Stops the application and returns once it has shut down. */
  @Override
  void close();
}

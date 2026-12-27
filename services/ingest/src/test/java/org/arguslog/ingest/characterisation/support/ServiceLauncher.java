package org.arguslog.ingest.characterisation.support;

import java.net.URI;
import java.util.Map;

/**
 * The only seam that knows the framework under test. Settings use the environment variable names
 * the service documents.
 */
public interface ServiceLauncher extends AutoCloseable {

  /** Starts the service with production guards on a free port and returns its base URL. */
  URI start(Map<String, String> settings);

  @Override
  void close();
}

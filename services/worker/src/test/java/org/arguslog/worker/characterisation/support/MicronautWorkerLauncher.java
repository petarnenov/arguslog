package org.arguslog.worker.characterisation.support;

import io.micronaut.runtime.server.EmbeddedServer;
import java.util.Map;
import org.arguslog.worker.support.WorkerContexts;

/** Micronaut implementation; the single class to replace when the framework changes. */
public final class MicronautWorkerLauncher implements WorkerLauncher {

  private EmbeddedServer server;

  @Override
  public void start(Map<String, String> settings) {
    server = WorkerContexts.serve(settings);
  }

  @Override
  public void close() {
    if (server != null) {
      server.getApplicationContext().close();
      server = null;
    }
  }
}

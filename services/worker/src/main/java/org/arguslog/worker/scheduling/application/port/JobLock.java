package org.arguslog.worker.scheduling.application.port;

/** Keeps a scheduled job from running on several replicas at the same time. */
public interface JobLock {

  /** Runs the work only when this replica obtains the named lock; otherwise it does nothing. */
  void runExclusively(String name, Runnable work);
}

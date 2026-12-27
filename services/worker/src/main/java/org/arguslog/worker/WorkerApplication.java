package org.arguslog.worker;

import io.micronaut.runtime.Micronaut;

public class WorkerApplication {

  public static void main(String[] args) {
    Micronaut.run(WorkerApplication.class, args);
  }
}

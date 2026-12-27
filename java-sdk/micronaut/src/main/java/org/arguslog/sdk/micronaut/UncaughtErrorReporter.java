package org.arguslog.sdk.micronaut;

import java.lang.Thread.UncaughtExceptionHandler;
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.Level;

/** Reports errors that end a thread, then leaves them to the handler that was there before. */
final class UncaughtErrorReporter implements UncaughtExceptionHandler {

  private final UncaughtExceptionHandler previous;

  UncaughtErrorReporter(UncaughtExceptionHandler previous) {
    this.previous = previous == null ? UncaughtErrorReporter::printLikeTheJvm : previous;
  }

  @Override
  public void uncaughtException(Thread thread, Throwable error) {
    try {
      Arguslog.captureUnhandled(error, CaptureTags.of("uncaught-thread").at(Level.FATAL));
    } finally {
      previous.uncaughtException(thread, error);
    }
  }

  /** The JVM prints the trace only while no default handler is set. */
  private static void printLikeTheJvm(Thread thread, Throwable error) {
    System.err.print("Exception in thread \"" + thread.getName() + "\" ");
    error.printStackTrace();
  }
}

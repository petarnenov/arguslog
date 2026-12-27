package org.arguslog.sdk;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;

/** Remembers which throwable instances were captured recently, without keeping them alive. */
final class RecentCaptures {

  private static final int CAPACITY = 64;
  private static final int MAX_CAUSE_DEPTH = 50;
  private static final long WINDOW_NANOS = Duration.ofSeconds(1).toNanos();

  private final Deque<Capture> captures = new ArrayDeque<>(CAPACITY);
  private final LongSupplier nanoClock;

  RecentCaptures(LongSupplier nanoClock) {
    this.nanoClock = nanoClock;
  }

  /**
   * Remembers the instance unless it or one of its causes was captured within the window, and
   * returns false in that case.
   */
  synchronized boolean add(Throwable error) {
    long now = nanoClock.getAsLong();
    forgetExpired(now);
    if (captures.stream().anyMatch(capture -> isInChain(error, capture))) {
      return false;
    }
    remember(error, now);
    return true;
  }

  /** Remembers the instance in any case, which starts its window again. */
  synchronized void record(Throwable error) {
    long now = nanoClock.getAsLong();
    forgetExpired(now);
    captures.removeIf(capture -> capture.error().refersTo(error));
    remember(error, now);
  }

  private void forgetExpired(long now) {
    captures.removeIf(capture -> now - capture.nanos() > WINDOW_NANOS);
  }

  private void remember(Throwable error, long now) {
    if (captures.size() == CAPACITY) {
      captures.removeFirst();
    }
    captures.addLast(new Capture(new WeakReference<>(error), now));
  }

  private static boolean isInChain(Throwable error, Capture capture) {
    Throwable link = error;
    // Bounded because a cause chain can be cyclic.
    for (int depth = 0; link != null && depth < MAX_CAUSE_DEPTH; depth++, link = link.getCause()) {
      if (capture.error().refersTo(link)) return true;
    }
    return false;
  }

  private record Capture(WeakReference<Throwable> error, long nanos) {}
}

package org.arguslog.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class RecentCapturesTest {

  private static final long WINDOW_NANOS = Duration.ofSeconds(1).toNanos();
  private static final int CAPACITY = 64;

  private final AtomicLong clock = new AtomicLong();
  private final RecentCaptures captures = new RecentCaptures(clock::get);

  @Test
  void rejectsSameInstanceWithinWindow() {
    Throwable error = new IllegalStateException();

    assertThat(captures.add(error)).isTrue();
    clock.addAndGet(WINDOW_NANOS);

    assertThat(captures.add(error)).isFalse();
  }

  @Test
  void acceptsAfterWindow() {
    Throwable error = new IllegalStateException();
    captures.add(error);

    clock.addAndGet(WINDOW_NANOS + 1);

    assertThat(captures.add(error)).isTrue();
  }

  @Test
  void acceptsAnotherInstanceOfTheSameError() {
    captures.add(new IllegalStateException("same"));

    assertThat(captures.add(new IllegalStateException("same"))).isTrue();
  }

  @Test
  void rejectsWrapperOfCapturedCause() {
    Throwable cause = new IllegalStateException();
    captures.add(cause);

    assertThat(captures.add(new RuntimeException(new RuntimeException(cause)))).isFalse();
  }

  @Test
  void survivesCyclicCauses() {
    captures.add(new IllegalStateException());
    Throwable first = new RuntimeException();
    Throwable second = new RuntimeException(first);
    first.initCause(second);

    assertTimeoutPreemptively(
        Duration.ofSeconds(5), () -> assertThat(captures.add(first)).isTrue());
  }

  @Test
  void forgetsTheOldestCaptureWhenFull() {
    Throwable oldest = new IllegalStateException();
    Throwable secondOldest = new IllegalStateException();
    captures.add(oldest);
    captures.add(secondOldest);
    Throwable[] kept =
        IntStream.range(0, CAPACITY - 1)
            .mapToObj(i -> new IllegalStateException())
            .toArray(Throwable[]::new);
    for (Throwable error : kept) {
      captures.add(error);
    }

    assertThat(captures.add(secondOldest)).isFalse();
    assertThat(captures.add(oldest)).isTrue();
  }

  @Test
  void recordingAgainRestartsTheWindow() {
    Throwable error = new IllegalStateException();
    captures.record(error);
    clock.addAndGet(WINDOW_NANOS * 9 / 10);
    captures.record(error);

    clock.addAndGet(WINDOW_NANOS * 3 / 10);
    assertThat(captures.add(error)).isFalse();

    clock.addAndGet(WINDOW_NANOS * 8 / 10);
    assertThat(captures.add(error)).isTrue();
  }

  @Test
  void recordingOneInstanceAgainForgetsNoOtherCapture() {
    Throwable oldest = new IllegalStateException();
    Throwable repeated = new IllegalStateException();
    captures.add(oldest);

    for (int i = 0; i < CAPACITY; i++) {
      captures.record(repeated);
    }

    assertThat(captures.add(oldest)).isFalse();
  }

  @Test
  void recordingAgainMakesTheCaptureTheNewest() {
    Throwable[] errors =
        IntStream.range(0, CAPACITY)
            .mapToObj(i -> new IllegalStateException())
            .toArray(Throwable[]::new);
    for (Throwable error : errors) {
      captures.add(error);
    }
    captures.record(errors[0]);

    captures.record(new IllegalStateException());

    assertThat(captures.add(errors[0])).isFalse();
    assertThat(captures.add(errors[1])).isTrue();
  }

  @Test
  void doesNotKeepCapturedErrorsAlive() {
    WeakReference<Throwable> captured = captureUnreferencedError();

    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(
            () -> {
              System.gc();
              assertThat(captured.get()).isNull();
            });
  }

  private WeakReference<Throwable> captureUnreferencedError() {
    Throwable error = new IllegalStateException();
    captures.add(error);
    return new WeakReference<>(error);
  }
}

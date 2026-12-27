package org.arguslog.sdk.micronaut;

import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.scheduling.annotation.Async;
import io.micronaut.scheduling.annotation.Scheduled;
import io.micronaut.websocket.annotation.OnMessage;
import io.micronaut.websocket.annotation.ServerWebSocket;
import io.micronaut.websocket.event.WebSocketSessionClosedEvent;
import jakarta.inject.Singleton;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import reactor.core.publisher.Mono;

/** Work outside a request that fails with nobody waiting for the result. */
final class BackgroundTestBeans {

  private BackgroundTestBeans() {}

  record Job(String name) {}

  @ServerWebSocket("/socket")
  @Requires(property = "test.app", value = "background")
  static class FailingSocket {
    @OnMessage
    void onMessage(String message) {
      throw new TestFailure("websocket");
    }
  }

  @Singleton
  @Requires(property = "test.app", value = "background")
  static class ClosedSocket {
    private final CountDownLatch closed = new CountDownLatch(1);

    @EventListener
    void on(WebSocketSessionClosedEvent event) {
      closed.countDown();
    }

    boolean await() throws InterruptedException {
      return closed.await(20, TimeUnit.SECONDS);
    }
  }

  @Singleton
  @Requires(property = "test.app", value = "scheduled")
  static class FailingSchedule {
    @Scheduled(initialDelay = "10ms")
    void run() {
      throw new TestFailure("scheduled");
    }
  }

  @Singleton
  @Requires(property = "test.app", value = "background")
  static class AsyncWork {
    private final ApplicationEventPublisher<Job> jobs;

    AsyncWork(ApplicationEventPublisher<Job> jobs) {
      this.jobs = jobs;
    }

    void publishJob() {
      jobs.publishEvent(new Job("report"));
    }

    @Async
    void asyncVoid() {
      throw new TestFailure("async-void");
    }

    @Async
    Mono<String> asyncMono() {
      return Mono.error(new TestFailure("async-mono"));
    }
  }

  @Singleton
  @Requires(property = "test.app", value = "background")
  static class AsyncListener {
    @Async
    @EventListener
    void on(Job job) {
      throw new TestFailure("async-listener");
    }
  }
}

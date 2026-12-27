package org.arguslog.sdk.micronaut;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.server.types.files.StreamedFile;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.IntFunction;
import reactor.core.publisher.Flux;

/** Responses that fail, or are abandoned by the client, after they have started. */
final class StreamTestBeans {
  private static final String CHUNK = "x".repeat(20_000);
  private static final Duration PAUSE = Duration.ofMillis(20);

  private StreamTestBeans() {}

  @Singleton
  @Requires(property = "test.app", value = "streams")
  static class Abandoned {
    final CountDownLatch latch = new CountDownLatch(1);
  }

  @Controller("/late")
  @Requires(property = "test.app", value = "streams")
  static class LateFailureController {
    @Get("/json")
    Flux<Map<String, String>> json() {
      return failingAfterThree(index -> Map.of("value", CHUNK));
    }

    @Get(value = "/sse", produces = MediaType.TEXT_EVENT_STREAM)
    Flux<String> sse() {
      return failingAfterThree(index -> "event " + index);
    }

    @Get("/file")
    StreamedFile file() {
      return new StreamedFile(
          new InputStream() {
            private int read;

            @Override
            public int read() throws IOException {
              if (read++ > 300_000) {
                throw new IOException("late-failure");
              }
              return 'a';
            }
          },
          MediaType.APPLICATION_OCTET_STREAM_TYPE);
    }

    private static <T> Flux<T> failingAfterThree(IntFunction<T> item) {
      return Flux.range(0, 3)
          .delayElements(PAUSE)
          .map(item::apply)
          .concatWith(Flux.error(new TestFailure("late-failure")));
    }
  }

  @Controller("/stream")
  @Requires(property = "test.app", value = "streams")
  static class EndlessController {
    private final Abandoned abandoned;

    EndlessController(Abandoned abandoned) {
      this.abandoned = abandoned;
    }

    @Get("/json")
    Flux<Map<String, String>> json() {
      return Flux.range(0, Integer.MAX_VALUE)
          .delayElements(PAUSE)
          .map(index -> Map.of("value", CHUNK))
          .doOnCancel(abandoned.latch::countDown);
    }

    @Get("/file")
    StreamedFile file() {
      return new StreamedFile(
          new InputStream() {
            @Override
            public int read() {
              return 'a';
            }

            @Override
            public void close() {
              abandoned.latch.countDown();
            }
          },
          MediaType.APPLICATION_OCTET_STREAM_TYPE);
    }
  }
}

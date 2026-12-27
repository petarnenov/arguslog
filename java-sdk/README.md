# Arguslog Java SDK

[![Maven Central](https://img.shields.io/maven-central/v/org.arguslog/java-sdk.svg)](https://central.sonatype.com/artifact/org.arguslog/java-sdk)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0)

Java SDK for [Arguslog](https://github.com/petarnenov/arguslog) — a multi-tenant error tracking platform.
Captures exceptions and messages from any JVM application and ships them asynchronously to
the Arguslog ingest endpoint.

Four integration paths, pick what matches your stack:

1. **Plain Java** — call the static `Arguslog` facade directly.
2. **Spring Boot** — drop in the JAR, add a property, autoconfig handles the rest.
3. **Micronaut** — add `java-sdk-micronaut` and configure `arguslog.*`; unhandled exceptions are
   captured automatically.
4. **Logback** — register the appender once and every `log.error(…)` call ships its throwable.

Java 25 is the supported baseline. `java-sdk` has no required runtime dependencies; its Spring Boot
and Logback integrations are activated only when those libraries are already on the classpath.

## Install

Micronaut applications depend on `org.arguslog:java-sdk-micronaut` instead, which brings
`java-sdk` with it.

### Gradle (Kotlin DSL)

```kotlin
dependencies {
    implementation("org.arguslog:java-sdk:3.0.0")
    // Micronaut: implementation("org.arguslog:java-sdk-micronaut:3.0.0")
}
```

### Gradle (Groovy DSL)

```groovy
dependencies {
    implementation 'org.arguslog:java-sdk:3.0.0'
    // Micronaut: implementation 'org.arguslog:java-sdk-micronaut:3.0.0'
}
```

### Maven

```xml
<dependency>
  <groupId>org.arguslog</groupId>
  <artifactId>java-sdk</artifactId> <!-- Micronaut: java-sdk-micronaut -->
  <version>3.0.0</version>
</dependency>
```

## Quick start

### Plain Java

```java
import org.arguslog.sdk.Arguslog;
import org.arguslog.sdk.ArguslogOptions;

Arguslog.init(
    ArguslogOptions.builder()
        .dsn("arguslog://<publicKey>@<host>/api/<projectId>")
        .environment("production")
        .release("1.4.0")
        .build());

try {
    riskyThing();
} catch (Exception e) {
    Arguslog.captureException(e);
}

// On shutdown — flushes the in-memory queue with a 2-second deadline by default.
Arguslog.close();
```

### Spring Boot

Add the dependency, set one property, done. The autoconfig wires the client at
`@PostConstruct` and flushes at `@PreDestroy`. Tested with Spring Boot 3.5.16.

```yaml
arguslog:
  dsn: ${ARGUSLOG_DSN:} # empty value → SDK is a no-op (safe for local dev / tests)
  environment: ${SPRING_PROFILES_ACTIVE:dev}
  release: ${ARGUSLOG_RELEASE:0.0.1-SNAPSHOT}
  sample-rate: 1.0
  scrubbing: true # built-in PII scrubbing on messages + stacks
```

Capture from any bean:

```java
import org.arguslog.sdk.Arguslog;

@RestController
class CheckoutController {
    @PostMapping("/checkout")
    public ResponseEntity<?> checkout(@RequestBody CartDto cart) {
        try {
            return ResponseEntity.ok(service.process(cart));
        } catch (PaymentException e) {
            Arguslog.captureException(e);
            throw e;
        }
    }
}
```

### Micronaut

Add `org.arguslog:java-sdk-micronaut` and configure the DSN. No bean, appender or other code is
needed.

```yaml
arguslog:
  dsn: ${ARGUSLOG_DSN:} # empty value → SDK is a no-op
  environment: ${MICRONAUT_ENVIRONMENTS:dev}
  release: ${ARGUSLOG_RELEASE:0.0.1-SNAPSHOT}
```

If you wrote an `ArguslogSetup` class that calls `Arguslog.init` yourself, delete it.

| Key                             | Default | Notes                                                        |
| ------------------------------- | ------- | ------------------------------------------------------------ |
| `arguslog.enabled`              | `true`  | `false` switches the SDK off.                                |
| `arguslog.dsn`                  | _none_  | See "DSN format". Without it the SDK is a no-op.             |
| `arguslog.environment`          | _none_  | E.g. `production`, `staging`.                                |
| `arguslog.release`              | _none_  | Free-form version tag.                                       |
| `arguslog.sample-rate`          | `1.0`   | Fraction of events kept, 0.0–1.0.                            |
| `arguslog.max-queue-size`       | `256`   | Bounded queue size; dropped on overflow.                     |
| `arguslog.flush-timeout`        | `2s`    | Max wait for queued events on shutdown.                      |
| `arguslog.scrubbing`            | `true`  | Built-in scrubbing on messages and stacks.                   |
| `arguslog.extra-scrub-patterns` | _empty_ | Additional regexes applied alongside the built-ins.          |
| `arguslog.debug`                | `false` | Logs send attempts to `System.err`. Never use in production. |

A blank value counts as absent, so the default applies. `enabled`, `scrubbing` and `debug` accept
`true`, `yes`, `y`, `on`, `false`, `no`, `n` and `off`, in any letter case. An invalid value leaves the
SDK off and logs one warning; the application still starts.

**Captured**

- Unhandled route, filter, serialization and lazy-bean errors.
- Errors of reactive and `CompletionStage` results returned by a route.
- Errors after the response has started (JSON stream, SSE, file, HTTP/2).
- WebSocket, `@Scheduled`, `@Async void`, `@Async` `Mono` and asynchronous event listener errors.
- Uncaught exceptions on platform and virtual threads, `executor.execute` and the Netty event loop.
- Startup and `@PreDestroy` failures.

**Not captured**

- Failures that stay in a `Future`: `submit`, `runAsync`, `publishEventAsync`, `@Async` returning a
  `CompletableFuture`, and `execute` on the scheduled pool.
- Errors handled by your application, including a catch-all `ExceptionHandler<Throwable>`.
- Without Logback: startup failures and other errors that are only logged by the framework. HTTP and
  uncaught-thread capture still work.
- Errors from a framework logger that is set to `OFF`.

The automatic hooks report one failure once: repeats of the same throwable, or of a wrapper around
it, within 1 s are merged. So a reused exception object or a shared cause is counted once per window.
Explicit `Arguslog.captureException` calls always send, and each one starts that window again. If you also put the Arguslog appender on the
root logger, its event can win and then carries no request tags.

### Logback (no manual capture calls)

Add the appender to your `logback.xml` (`logback-spring.xml` in Spring Boot) and any
`log.error(…, throwable)` call ships the exception automatically. The appender is a no-op until
`Arguslog.init` runs (typically via the Spring Boot or Micronaut integration above), so it's safe to
declare in shared base configs. Micronaut applications need it only for errors they log themselves;
unhandled errors are captured without it.

The two `include` lines are for Spring Boot; other applications define their own `CONSOLE` appender
instead.

```xml
<configuration>
    <include resource="org/springframework/boot/logging/logback/defaults.xml"/>
    <include resource="org/springframework/boot/logging/logback/console-appender.xml"/>

    <appender name="ARGUSLOG" class="org.arguslog.sdk.logback.ArguslogLogbackAppender">
        <minLevel>ERROR</minLevel>     <!-- or WARN to widen the funnel -->
    </appender>

    <root level="INFO">
        <appender-ref ref="CONSOLE"/>
        <appender-ref ref="ARGUSLOG"/>
    </root>
</configuration>
```

The appender uses `UnsynchronizedAppenderBase` — it doesn't take Logback's per-event lock,
so high-volume loggers won't serialize on it. The SDK's own bounded queue is the back-pressure
boundary; once full, new events are dropped instead of blocking the application thread.

## DSN format

```
arguslog://<publicKey>@<host>/api/<projectId>
```

The custom `arguslog://` scheme keeps the DSN string visually distinct from the actual
transport URL — the SDK parses it, picks `http` for loopback hosts and `https` everywhere
else, and POSTs events to `<scheme>://<host>/api/<projectId>/events`. Get the full DSN
from your Arguslog project's "Copy DSN" modal; the public key is project-scoped and safe
to embed in env vars (it grants ingest only, no read access).

## API reference

### `Arguslog.init(ArguslogOptions)`

| Builder field                       | Type     | Default | Notes                                                           |
| ----------------------------------- | -------- | ------- | --------------------------------------------------------------- |
| `dsn(String)`                       | required | _none_  | See "DSN format".                                               |
| `environment(String)`               | optional | _none_  | E.g. `production`, `staging`.                                   |
| `release(String)`                   | optional | _none_  | Free-form version tag.                                          |
| `sampleRate(double)`                | 0.0–1.0  | `1.0`   | Fraction of events kept.                                        |
| `maxQueueSize(int)`                 |          | `256`   | Bounded queue size; dropped on overflow.                        |
| `flushTimeout(Duration)`            |          | `2s`    | Max wait on `close()` / `flush()`.                              |
| `scrubbingEnabled(boolean)`         |          | `true`  | Built-in regex scrubbing on messages + stack frames.            |
| `extraScrubPatterns(List<Pattern>)` |          | _empty_ | Additional regexes applied alongside the built-ins.             |
| `debug(boolean)`                    |          | `false` | Logs send attempts to `System.err`. Never enable in production. |

### `Arguslog.captureException(Throwable)`

Captures a thrown exception and returns the generated event id. Returns `null` if the SDK
isn't initialized — call sites can stay unconditional.

### `Arguslog.captureException(Throwable, ArguslogContext)`

Same as above, with extra context: tags, structured `extra` data, user id, and event level.

```java
Arguslog.captureException(e, ArguslogContext.empty()
    .withLevel(Level.ERROR)
    .withTag("feature", "checkout")
    .withTag("region", "eu-west-1"));
```

### `Arguslog.captureMessage(String, Level)`

Sends a message-only event (no stack trace).

### `Arguslog.close()`

Flushes the queue and stops the worker thread. Spring Boot's autoconfig calls this at
`@PreDestroy`; in plain Java apps, register a JVM shutdown hook or call from your own
lifecycle.

## Threading model

Captures are non-blocking — `captureException` enqueues the event and returns immediately.
A single daemon worker thread (`arguslog-sender-N`) drains the queue and POSTs events one at
a time. Drops on full queue keep the application thread predictable; the threshold is
`maxQueueSize` (default 256).

## Privacy / scrubbing

Built-in regex patterns redact common PII (emails, IPs, JWT-ish tokens) and the user and password
of a URL (`scheme://user:password@host`) from message strings and stack frame text before send. Supply additional patterns via `extraScrubPatterns(...)`
on the builder. Disable entirely with `scrubbingEnabled(false)` when you control the input.

## License

Apache-2.0 — see the [license text](https://www.apache.org/licenses/LICENSE-2.0). Apache-2.0
was chosen specifically for the Java SDK to provide an explicit patent grant; the JS SDKs
ship under MIT.

package org.arguslog.sdk.micronaut.testsupport;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** A separate JVM, for what happens once per process or when it ends. */
public final class ForkedJvm implements AutoCloseable {

  private static final long TIMEOUT_SECONDS = 60;

  private final Process process;
  private final Path output;

  private ForkedJvm(Process process, Path output) {
    this.process = process;
    this.output = output;
  }

  public static Result run(Class<?> main, String... arguments) {
    try (ForkedJvm jvm = start(main, path -> true, Map.of(), arguments)) {
      return jvm.awaitExit();
    }
  }

  public static Result runWithout(String classpathEntry, Class<?> main, String... arguments) {
    try (ForkedJvm jvm = start(main, path -> !path.contains(classpathEntry), Map.of(), arguments)) {
      return jvm.awaitExit();
    }
  }

  public static ForkedJvm start(
      Class<?> main,
      Predicate<String> onClasspath,
      Map<String, String> environment,
      String... arguments) {
    String classpath =
        Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
            .filter(onClasspath)
            .collect(Collectors.joining(File.pathSeparator));
    List<String> command =
        new ArrayList<>(
            List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                classpath,
                main.getName()));
    command.addAll(List.of(arguments));
    try {
      Path output = Files.createTempFile("forked-jvm", ".log");
      output.toFile().deleteOnExit();
      ProcessBuilder builder =
          new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
      builder.environment().keySet().removeIf(name -> name.startsWith("ARGUSLOG_"));
      builder.environment().putAll(environment);
      return new ForkedJvm(builder.start(), output);
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  public void awaitOutput(String marker) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
    while (!output().lines().anyMatch(marker::equals)) {
      if (!process.isAlive() || System.nanoTime() > deadline) {
        throw new AssertionError("forked JVM never printed " + marker + ": " + output());
      }
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
    }
  }

  public void terminate() {
    process.destroy();
  }

  public Result awaitExit() {
    try {
      if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        throw new AssertionError("forked JVM did not exit: " + output());
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new AssertionError(interrupted);
    }
    return new Result(process.exitValue(), output());
  }

  private String output() {
    try {
      return Files.readString(output);
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  @Override
  public void close() {
    process.destroyForcibly();
  }

  public record Result(int exitCode, String output) {}
}

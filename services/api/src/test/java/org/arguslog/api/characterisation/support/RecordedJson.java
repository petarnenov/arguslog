package org.arguslog.api.characterisation.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Compares a response body with the one recorded under {@code characterisation/api}. Values that
 * legitimately differ between runs are replaced by placeholders on both sides of the comparison.
 */
public final class RecordedJson {

  private static final Duration RUN_WINDOW = Duration.ofDays(1);

  private RecordedJson() {}

  public static void assertMatches(String name, Object actual) {
    Object normalised = normalise("", actual);
    String resource = "characterisation/api/" + name + ".json";
    String recorded = read(resource);
    Object expected = recorded == null ? null : Json.parse(recorded);
    if (!normalised.equals(expected)) {
      writeActual(name, Json.write(normalised));
    }
    assertThat(normalised).as("recorded body %s", resource).isEqualTo(expected);
  }

  private static Object normalise(String key, Object value) {
    if (value instanceof Map<?, ?> map) {
      Map<String, Object> result = new LinkedHashMap<>();
      map.forEach((k, v) -> result.put((String) k, normalise((String) k, v)));
      return result;
    }
    if (value instanceof List<?> list) {
      return list.stream().map(item -> normalise(key, item)).collect(Collectors.toList());
    }
    return value instanceof String text ? placeholder(key, text) : value;
  }

  private static String placeholder(String key, String text) {
    if (key.equals("day")) {
      return "<day>";
    }
    if (key.equals("until")) {
      return "<until>";
    }
    if (key.equals("prefix")) {
      return "<prefix:" + text.length() + ">";
    }
    return isFromThisRun(text) ? "<now>" : text;
  }

  private static boolean isFromThisRun(String text) {
    try {
      return Duration.between(Instant.parse(text), Instant.now()).abs().compareTo(RUN_WINDOW) < 0;
    } catch (DateTimeParseException notATimestamp) {
      return false;
    }
  }

  private static String read(String resource) {
    try (InputStream stream = RecordedJson.class.getClassLoader().getResourceAsStream(resource)) {
      return stream == null ? null : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void writeActual(String name, String body) {
    try {
      Path directory = Files.createDirectories(Path.of("build", "characterisation-actual"));
      Files.writeString(directory.resolve(name + ".json"), body + "\n");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}

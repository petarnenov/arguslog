package org.arguslog.sdk.micronaut;

import io.micronaut.core.value.PropertyResolver;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.arguslog.sdk.ArguslogOptions;
import org.arguslog.sdk.Dsn;

/** The {@code arguslog.*} configuration, read before any bean exists. */
final class ArguslogSettings {

  private final PropertyResolver configuration;

  ArguslogSettings(PropertyResolver configuration) {
    this.configuration = configuration;
  }

  /**
   * Empty when the SDK is switched off or has no DSN. A blank value counts as absent. Throws on an
   * invalid value, with a message that names the key and never the value.
   */
  Optional<ArguslogOptions> options() {
    if (!flag("enabled").orElse(true)) {
      return Optional.empty();
    }
    return text("dsn").map(this::options);
  }

  private ArguslogOptions options(String dsn) {
    Dsn.parse(dsn);
    ArguslogOptions.Builder options = ArguslogOptions.builder().dsn(dsn);
    text("environment").ifPresent(options::environment);
    text("release").ifPresent(options::release);
    value("sample-rate", Double.class).ifPresent(options::sampleRate);
    value("max-queue-size", Integer.class).ifPresent(options::maxQueueSize);
    value("flush-timeout", Duration.class).ifPresent(options::flushTimeout);
    flag("scrubbing").ifPresent(options::scrubbingEnabled);
    flag("debug").ifPresent(options::debug);
    options.extraScrubPatterns(extraScrubPatterns());
    return options.build();
  }

  private List<Pattern> extraScrubPatterns() {
    return configuration.getProperty("arguslog.extra-scrub-patterns", String[].class).stream()
        .flatMap(Arrays::stream)
        .filter(pattern -> !pattern.isBlank())
        .map(Pattern::compile)
        .toList();
  }

  private Optional<String> text(String name) {
    return configuration
        .getProperty("arguslog." + name, String.class)
        .filter(value -> !value.isBlank());
  }

  /** The configuration turns a value it cannot convert into an absent one, hence the check. */
  private <T> Optional<T> value(String name, Class<T> type) {
    return text(name)
        .map(
            present ->
                configuration
                    .getProperty("arguslog." + name, type)
                    .orElseThrow(() -> invalid(name)));
  }

  /** Parsed here because the configuration reads every unknown word as false. */
  private Optional<Boolean> flag(String name) {
    return text(name)
        .map(
            word ->
                switch (word.strip().toLowerCase(Locale.ROOT)) {
                  case "true", "yes", "y", "on" -> true;
                  case "false", "no", "n", "off" -> false;
                  default -> throw invalid(name);
                });
  }

  private static IllegalArgumentException invalid(String name) {
    return new IllegalArgumentException("Invalid value for arguslog." + name);
  }
}

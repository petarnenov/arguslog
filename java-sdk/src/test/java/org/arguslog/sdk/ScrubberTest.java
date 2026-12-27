package org.arguslog.sdk;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ScrubberTest {

  @Test
  void redactsEmailsAndJwts() {
    Scrubber s = new Scrubber(true, List.of());
    assertThat(s.scrub("contact pesho@example.com")).isEqualTo("contact [Filtered]");
    String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc";
    assertThat(s.scrub("token=" + jwt)).isEqualTo("token=[Filtered]");
  }

  @ParameterizedTest
  @CsvSource({
    "jdbc:postgresql://arguslog:fake-marker-pw@db host:5432/arguslog,"
        + " jdbc:postgresql://[Filtered]db host:5432/arguslog",
    "postgresql://arguslog:fake-marker-pw@localhost:5432/arguslog,"
        + " postgresql://[Filtered]localhost:5432/arguslog",
    "redis://default:fake-marker-pw@cache host:6379, redis://[Filtered]cache host:6379",
    "redis://:fake-marker-pw@localhost:6379, redis://[Filtered]localhost:6379",
    "redis://svc:fake!marker#p@ss?word@example.com:6379, redis://[Filtered]example.com:6379",
    "redis://:fake marker@cache:6379, redis://[Filtered]cache:6379",
    "redis://svc:fake/marker@cache:6379, redis://[Filtered]cache:6379",
    "postgresql://arguslog:p@fake/marker@localhost:5432/arguslog,"
        + " postgresql://[Filtered]localhost:5432/arguslog",
    "redis://fake-marker@cache host:6379, redis://[Filtered]cache host:6379",
  })
  void redactsTheUserAndPasswordOfAUrl(String url, String scrubbed) {
    Scrubber s = new Scrubber(true, List.of());

    assertThat(s.scrub("cannot use " + url)).isEqualTo("cannot use " + scrubbed);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "jdbc:postgresql://localhost:5432/arguslog",
        "redis://localhost:6379",
        "https://example.com:443/path?m=1",
        "http://host:8080/a@b",
        "https://host/a:b@c",
        "https://example.com answered 500 to @arguslog/web",
        "https://example.com: 500 from Handler@1f2e",
      })
  void leavesAUrlWithoutCredentialsAlone(String url) {
    Scrubber s = new Scrubber(true, List.of());

    assertThat(s.scrub("calling " + url)).isEqualTo("calling " + url);
  }

  @Test
  void leavesContentWhenDisabled() {
    Scrubber s = new Scrubber(false, List.of());
    assertThat(s.scrub("a@b.com")).isEqualTo("a@b.com");
  }

  @Test
  void appliesExtraPatterns() {
    Scrubber s = new Scrubber(true, List.of(Pattern.compile("SECRET-\\w+")));
    assertThat(s.scrub("hello SECRET-XYZ world")).isEqualTo("hello [Filtered] world");
  }
}

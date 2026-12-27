package org.arguslog.sdk.micronaut;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.arguslog.sdk.Arguslog;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ClassFileVersionTest {

  private static final int JAVA_25 = 69;

  @ParameterizedTest
  @ValueSource(classes = {Arguslog.class, ArguslogContextConfigurer.class})
  void everyClassIsJava25(Class<?> publishedType) throws Exception {
    Path location = locationOf(publishedType);

    if (Files.isDirectory(location)) {
      assertClassesAreJava25(location);
    } else {
      try (FileSystem jar = FileSystems.newFileSystem(location)) {
        assertClassesAreJava25(jar.getPath("/"));
      }
    }
  }

  private static Path locationOf(Class<?> type) throws URISyntaxException {
    return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
  }

  private static void assertClassesAreJava25(Path root) throws IOException {
    List<Path> classes;
    try (Stream<Path> files = Files.walk(root)) {
      classes = files.filter(file -> file.toString().endsWith(".class")).toList();
    }

    assertThat(classes).isNotEmpty();
    for (Path file : classes) {
      assertThat(majorVersion(file)).as(file.toString()).isEqualTo(JAVA_25);
    }
  }

  private static int majorVersion(Path file) throws IOException {
    try (InputStream stream = Files.newInputStream(file);
        DataInputStream data = new DataInputStream(stream)) {
      data.readInt();
      data.readUnsignedShort();
      return data.readUnsignedShort();
    }
  }
}

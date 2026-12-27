package org.arguslog.sdk;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ClassFileVersionTest {

  private static final int JAVA_25_MAJOR = 69;

  @Test
  void everyClassIsJava25() throws IOException, URISyntaxException {
    Path compiled =
        Path.of(Arguslog.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    if (Files.isDirectory(compiled)) {
      assertJava25(compiled);
      return;
    }
    try (FileSystem jar = FileSystems.newFileSystem(compiled)) {
      assertJava25(jar.getPath("/"));
    }
  }

  private static void assertJava25(Path root) throws IOException {
    try (Stream<Path> files = Files.walk(root)) {
      List<Path> classes = files.filter(file -> file.toString().endsWith(".class")).toList();

      assertThat(classes)
          .extracting(file -> file.getFileName().toString())
          .contains("Arguslog.class", "ArguslogLogbackAppender.class");
      assertThat(classes)
          .allSatisfy(file -> assertThat(majorVersion(file)).isEqualTo(JAVA_25_MAJOR));
    }
  }

  private static int majorVersion(Path classFile) {
    try (InputStream in = Files.newInputStream(classFile);
        DataInputStream data = new DataInputStream(in)) {
      data.skipNBytes(6);
      return data.readUnsignedShort();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}

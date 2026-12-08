package chc.structure;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes raw {@code .java} source files under a temp directory for structural-graph
 * tests. Unlike {@link chc.fixture.FixtureRepoBuilder}, this has no git involvement:
 * the parser reads a plain working tree, not history.
 */
public final class StructuralFixture {

  private final Path root;

  private StructuralFixture(Path root) {
    this.root = root;
  }

  public static StructuralFixture create(Path tempDir) {
    return new StructuralFixture(tempDir);
  }

  /** Writes a source file under {@code src/main/java/<relativePath>}. */
  public StructuralFixture write(String relativePath, String content) {
    try {
      Path target = root.resolve("src/main/java").resolve(relativePath);
      Files.createDirectories(target.getParent());
      Files.writeString(target, content, StandardCharsets.UTF_8);
      return this;
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to write fixture file " + relativePath, e);
    }
  }

  public Path root() {
    return root;
  }
}

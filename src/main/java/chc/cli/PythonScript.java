package chc.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

final class PythonScript {

  private PythonScript() {}

  /**
   * Resolves a mining script from an explicit path, then the environment variable, then the
   * {@code python/} directory of the install (the parent of the jar's directory, which is the
   * repository root when running from {@code target/}). The current working directory is never
   * searched, so a script cannot be picked up from whatever directory the command runs in.
   */
  static Path resolve(Path script, String envName, String filename) {
    if (script != null) return Files.isRegularFile(script) ? script.toAbsolutePath() : null;

    List<Path> candidates = new ArrayList<>();
    String env = System.getenv(envName);
    if (env != null && !env.isBlank()) candidates.add(Path.of(env));
    try {
      Path codeSource =
          Path.of(PythonScript.class.getProtectionDomain().getCodeSource().getLocation().toURI());
      Path base = codeSource.toAbsolutePath().getParent();
      if (base != null && base.getParent() != null) {
        candidates.add(base.getParent().resolve("python").resolve(filename));
      }
    } catch (Exception ignored) {
      // No code source location (unusual class loader): only the environment variable applies.
    }
    for (Path candidate : candidates) {
      if (Files.isRegularFile(candidate)) return candidate.toAbsolutePath();
    }
    return null;
  }
}

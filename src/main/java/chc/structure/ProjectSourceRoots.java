package chc.structure;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Discovers classpath source roots (e.g. {@code src/main/java}) under a project tree by
 * reading each {@code .java} file's package declaration and stripping the package-as-path
 * + filename suffix from its absolute path. This avoids requiring the caller to name roots
 * up front and works across multi-module layouts without parsing build files.
 */
public final class ProjectSourceRoots {

  private ProjectSourceRoots() {}

  /**
   * A file whose declared package does not match its directory path (jackson-databind's
   * {@code attic/ImmutableBitSet.java} declares a 5-segment package one directory deep) names no
   * source root and is skipped. Walking up blindly from it returned {@code null} on a relative
   * {@code projectRoot} (a crash) and a directory <em>outside</em> the project on an absolute one,
   * which then handed the type solver every source file under that directory.
   */
  public static List<Path> discover(Path projectRoot) throws IOException {
    Path gitDir = projectRoot.resolve(".git");
    Set<Path> roots = new LinkedHashSet<>();
    try (Stream<Path> files = Files.walk(projectRoot)) {
      files
          .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          .filter(p -> p.toString().endsWith(".java"))
          .filter(p -> !p.startsWith(gitDir))
          .map(ProjectSourceRoots::sourceRootOf)
          .filter(root -> root != null)
          .forEach(roots::add);
    }
    return List.copyOf(roots);
  }

  /**
   * The source root (e.g. {@code src/main/java}) that {@code file} sits under, given its package,
   * or {@code null} when the file's directory path does not end in its package's segments.
   */
  public static Path sourceRootOf(Path file) {
    String packageName = parsePackageName(file);
    Path root = file.getParent();
    if (packageName.isEmpty()) {
      return root;
    }
    String[] segments = packageName.split("\\.");
    for (int i = segments.length - 1; i >= 0; i--) {
      if (root == null
          || root.getFileName() == null
          || !root.getFileName().toString().equals(segments[i])) {
        return null;
      }
      root = root.getParent();
    }
    return root;
  }

  private static String parsePackageName(Path file) {
    return PackageNameReader.read(file);
  }
}

package chc.server;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.FileVisitResult;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;

/** Turns a client-supplied source string into a local directory, cloning git URLs into the data dir. */
final class SourceResolver {

  static final String REJECTED = "source must be an existing directory or a git URL";

  /** https only: plain http would let a network attacker substitute the source being audited. */
  private static final Set<String> GIT_SCHEMES = Set.of("https");

  /** Exactly one of the two fields is non-null. */
  record Resolved(Path localDir, String gitUrl) {}

  private SourceResolver() {}

  /** Validates the source. Throws IllegalArgumentException with a client-safe message on rejection. */
  static Resolved parse(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException("source is required");
    }
    Path dir = asDirectory(raw);
    if (dir != null) {
      return new Resolved(dir, null);
    }
    if (raw.startsWith("-") || hasWhitespaceOrControl(raw)) {
      throw new IllegalArgumentException(REJECTED);
    }
    if (isGitUrl(raw)) {
      return new Resolved(null, raw);
    }
    throw new IllegalArgumentException(REJECTED);
  }

  /**
   * Clones {@code url} into {@code dataDir/sources/<hash>}, replacing any earlier clone. A fetch
   * alone would leave HEAD and the working tree stale, so every job re-clones. Symbolic links in
   * the checkout are removed, so no later read can follow one out of the clone. Clones are not
   * pruned with their jobs: they stay until the same URL is cloned again or the directory is
   * deleted by hand.
   */
  static Path cloneOrFetch(String url, Path dataDir) throws GitAPIException, IOException {
    Path dir = dataDir.resolve("sources").resolve(cacheName(url));
    // Clone into a sibling .partial dir and rename on success, so a killed serve never leaves
    // a half clone under the final name for later jobs to reuse.
    Path partial = dir.resolveSibling(dir.getFileName() + ".partial");
    deleteTree(partial);
    deleteTree(dir);
    Files.createDirectories(dir.getParent());
    try {
      try (Git git =
          Git.cloneRepository().setURI(url).setDirectory(partial.toFile()).setTimeout(60).call()) {
        // closed before the rename
      }
      removeSymlinks(partial);
      Files.move(partial, dir, StandardCopyOption.ATOMIC_MOVE);
      return dir;
    } catch (GitAPIException | IOException | RuntimeException e) {
      deleteTree(partial);
      throw e;
    }
  }

  /** Deletes symbolic links in a checkout, leaving the .git directory alone. Never follows links. */
  static void removeSymlinks(Path root) throws IOException {
    Path gitDir = root.resolve(".git");
    Files.walkFileTree(
        root,
        new SimpleFileVisitor<>() {
          @Override
          public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            return dir.equals(gitDir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
            if (attrs.isSymbolicLink()) {
              Files.delete(file);
            }
            return FileVisitResult.CONTINUE;
          }
        });
  }

  /** Only absolute paths: a relative one would resolve against the server's working directory. */
  private static Path asDirectory(String raw) {
    try {
      Path p = Path.of(raw);
      return p.isAbsolute() && Files.isDirectory(p) ? p.normalize() : null;
    } catch (InvalidPathException e) {
      return null;
    }
  }

  /** http(s) only, no host starting with '-', and no userinfo at all (no credentials in URLs). */
  private static boolean isGitUrl(String raw) {
    URI uri;
    try {
      uri = new URI(raw);
    } catch (URISyntaxException e) {
      return false;
    }
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    if (!GIT_SCHEMES.contains(scheme) || uri.getHost() == null || uri.getHost().startsWith("-")) {
      return false;
    }
    return uri.getRawUserInfo() == null;
  }

  private static boolean hasWhitespaceOrControl(String raw) {
    return raw.codePoints()
        .anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c) || Character.isSpaceChar(c));
  }

  private static String cacheName(String url) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest).substring(0, 16);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static void deleteTree(Path dir) {
    try (Stream<Path> paths = Files.walk(dir)) {
      paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    } catch (IOException ignored) {
      // best effort: a leftover partial clone is retried or fails the next job
    }
  }
}

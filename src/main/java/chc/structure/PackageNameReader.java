package chc.structure;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Extracts a {@code .java} file's package name by scanning its source text for the leading
 * {@code package} declaration, instead of building a full JavaParser AST. {@link
 * ProjectSourceRoots} only needs this one identifier per file, and a full parse dominated its
 * walk-time cost on large trees.
 */
public final class PackageNameReader {

  private PackageNameReader() {}

  public static String read(Path file) {
    byte[] bytes;
    try {
      bytes = Files.readAllBytes(file);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    // Lenient decode (replaces invalid sequences instead of throwing): the package declaration
    // is plain ASCII in practice, so a stray non-UTF-8 byte elsewhere in the file (a legacy
    // Latin-1 source file, say) must not crash the whole discovery walk over it.
    return read(new String(bytes, StandardCharsets.UTF_8));
  }

  static String read(String source) {
    int i = skipTrivia(source, 0);
    if (!matchesKeyword(source, i, "package")) {
      return "";
    }
    i = skipTrivia(source, i + "package".length());
    StringBuilder name = new StringBuilder();
    while (true) {
      i = skipTrivia(source, i);
      if (i >= source.length()) {
        return "";
      }
      char c = source.charAt(i);
      if (Character.isJavaIdentifierPart(c) || c == '.') {
        name.append(c);
        i++;
      } else {
        break;
      }
    }
    i = skipTrivia(source, i);
    if (i >= source.length() || source.charAt(i) != ';') {
      return "";
    }
    return name.toString();
  }

  /** True if {@code source} has the whole word {@code keyword} (not a longer identifier) at {@code i}. */
  private static boolean matchesKeyword(String source, int i, String keyword) {
    if (!source.startsWith(keyword, i)) {
      return false;
    }
    int after = i + keyword.length();
    return after >= source.length() || !Character.isJavaIdentifierPart(source.charAt(after));
  }

  /** Skips whitespace, comments, and annotations that may precede a package declaration. */
  private static int skipTrivia(String source, int i) {
    while (true) {
      int before = i;
      while (i < source.length() && Character.isWhitespace(source.charAt(i))) {
        i++;
      }
      if (source.startsWith("//", i)) {
        int end = source.indexOf('\n', i);
        i = end < 0 ? source.length() : end + 1;
      } else if (source.startsWith("/*", i)) {
        int end = source.indexOf("*/", i + 2);
        i = end < 0 ? source.length() : end + 2;
      } else if (i < source.length() && source.charAt(i) == '@') {
        i = skipAnnotation(source, i);
      }
      if (i == before) {
        return i;
      }
    }
  }

  private static int skipAnnotation(String source, int i) {
    i++; // '@'
    while (i < source.length()
        && (Character.isJavaIdentifierPart(source.charAt(i)) || source.charAt(i) == '.')) {
      i++;
    }
    int j = i;
    while (j < source.length() && Character.isWhitespace(source.charAt(j))) {
      j++;
    }
    if (j >= source.length() || source.charAt(j) != '(') {
      return i;
    }
    int depth = 0;
    int k = j;
    while (k < source.length()) {
      char c = source.charAt(k);
      if (c == '"' || c == '\'') {
        k = skipLiteral(source, k);
        continue;
      }
      if (c == '(') {
        depth++;
      } else if (c == ')') {
        depth--;
        if (depth == 0) {
          return k + 1;
        }
      }
      k++;
    }
    return k;
  }

  private static int skipLiteral(String source, int i) {
    char quote = source.charAt(i);
    i++;
    while (i < source.length()) {
      char c = source.charAt(i);
      if (c == '\\') {
        i += 2;
        continue;
      }
      if (c == quote) {
        return i + 1;
      }
      i++;
    }
    return i;
  }
}

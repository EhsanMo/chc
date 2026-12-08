package chc.explain;

/**
 * Blanks out a Java source's comments and string, character, and text-block literals, keeping every
 * line break so line numbers and line-level diffs still line up. A name inside a comment or a string
 * is not a compile-time reference, so neither reach nor "the diff touches the
 * name" may count it: an earlier audit found Javadoc and log-message hits in both.
 *
 * <p>A lexer, not a parser: it never fails, and an unterminated literal or comment simply blanks to
 * the end of the text.
 */
final class JavaText {

  private JavaText() {}

  static String code(String source) {
    return mask(source, true);
  }

  /** Retains literal edits for diffing; use {@link #code} when matching identifiers. */
  static String withoutComments(String source) {
    return mask(source, false);
  }

  private static String mask(String source, boolean blankLiterals) {
    if (source == null) {
      return null;
    }
    StringBuilder out = new StringBuilder(source.length());
    int i = 0;
    int n = source.length();
    while (i < n) {
      char c = source.charAt(i);
      char next = i + 1 < n ? source.charAt(i + 1) : '\0';
      if (c == '/' && next == '/') {
        while (i < n && source.charAt(i) != '\n' && source.charAt(i) != '\r') {
          out.append(' ');
          i++;
        }
      } else if (c == '/' && next == '*') {
        out.append("  ");
        i += 2;
        while (i < n && !(source.charAt(i) == '*' && i + 1 < n && source.charAt(i + 1) == '/')) {
          out.append(blank(source.charAt(i)));
          i++;
        }
        if (i < n) {
          out.append("  ");
          i += 2;
        }
      } else if (c == '"' && source.startsWith("\"\"\"", i)) {
        int start = i;
        out.append("\"\"\"");
        i += 3;
        while (i < n && !source.startsWith("\"\"\"", i)) {
          if (source.charAt(i) == '\\' && i + 1 < n) {
            out.append(blank(source.charAt(i))).append(blank(source.charAt(i + 1)));
            i += 2;
          } else {
            out.append(blank(source.charAt(i)));
            i++;
          }
        }
        if (i < n) {
          out.append("\"\"\"");
          i += 3;
        }
        if (!blankLiterals) {
          out.replace(start, i, source.substring(start, i));
        }
      } else if (c == '"' || c == '\'') {
        int start = i;
        out.append(c);
        i++;
        while (i < n && source.charAt(i) != c && source.charAt(i) != '\n') {
          if (source.charAt(i) == '\\' && i + 1 < n) {
            out.append("  ");
            i += 2;
          } else {
            out.append(' ');
            i++;
          }
        }
        if (i < n && source.charAt(i) == c) {
          out.append(c);
          i++;
        }
        if (!blankLiterals) {
          out.replace(start, i, source.substring(start, i));
        }
      } else {
        out.append(c);
        i++;
      }
    }
    return out.toString();
  }

  private static char blank(char c) {
    return c == '\n' || c == '\r' ? c : ' ';
  }
}

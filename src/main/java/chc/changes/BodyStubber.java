package chc.changes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Replaces a method or constructor body with {@code {}} on both sides of a MODIFY pair when that
 * body is byte-identical in both revisions, so the parser never builds its AST. A member whose
 * header and body are both unchanged has equal canonical text on both sides, which is what {@link
 * MemberDiffer} would conclude after parsing it, so the stub cannot change the diff.
 *
 * <p>The scanner is text-only and conservative: it stubs only at type-body depth, never inside
 * an enclosing non-type block (initializers, anonymous classes, lambdas, enum constant bodies),
 * and returns the inputs unchanged on any doubt (unbalanced braces, unterminated literal or
 * comment).
 */
public final class BodyStubber {

  private static final int MIN_BODY_LENGTH = 80;

  private static final Pattern ANNOTATION =
      Pattern.compile("@(?!interface\\b)[\\w.$]+(\\s*\\([^()]*\\))?");
  private static final Pattern TYPE_HEADER = Pattern.compile("\\b(class|interface|enum|record)\\s+[A-Za-z_$]");
  private static final Pattern ENUM_HEADER = Pattern.compile("\\benum\\s+[A-Za-z_$]");
  private static final Pattern NEW_TOKEN = Pattern.compile("\\bnew\\b");
  private static final Pattern METHOD_TAIL = Pattern.compile("\\)\\s*(throws\\s+[^()]*)?$");
  private static final Pattern NAME_AT_END = Pattern.compile("[A-Za-z_$][\\w$]*$");
  private static final Pattern ENUM_CONSTANT_PREFIX = Pattern.compile("[\\s,]*[A-Za-z_$][\\w$]*");

  private BodyStubber() {}

  /** One method or constructor body: its member key and the span {@code [start, end)} of the braces. */
  private record Body(String key, int start, int end) {}

  /** Thrown when the scanner is not sure of the structure; {@link #stub} then returns the inputs. */
  private static final class Doubt extends RuntimeException {
    Doubt() {
      super(null, null, false, false);
    }
  }

  /** Kill switch: {@code -Dchc.stubBodies=false} disables stubbing (default on). */
  public static boolean enabled() {
    return !"false".equalsIgnoreCase(System.getProperty("chc.stubBodies", "true"));
  }

  /** Returns {@code {stubbedOld, stubbedNew}}; the inputs unchanged when nothing can be stubbed. */
  public static String[] stub(String oldText, String newText) {
    String[] unchanged = {oldText, newText};
    if (!enabled() || oldText.contains("\\u") || newText.contains("\\u")) {
      return unchanged; // unicode escapes can spell quotes/braces before lexing: not scannable
    }
    try {
      List<Body> oldBodies = scan(oldText);
      List<Body> newBodies = scan(newText);
      Map<String, Body> oldByKey = new HashMap<>();
      for (Body body : oldBodies) {
        oldByKey.put(body.key(), body);
      }
      Set<String> stubKeys = new HashSet<>();
      for (Body newBody : newBodies) {
        Body oldBody = oldByKey.get(newBody.key());
        if (oldBody == null) {
          continue;
        }
        String raw = newText.substring(newBody.start(), newBody.end());
        if (raw.length() > MIN_BODY_LENGTH
            && raw.equals(oldText.substring(oldBody.start(), oldBody.end()))) {
          stubKeys.add(newBody.key());
        }
      }
      if (stubKeys.isEmpty()) {
        return unchanged;
      }
      return new String[] {
        replaceBodies(oldText, oldBodies, stubKeys), replaceBodies(newText, newBodies, stubKeys)
      };
    } catch (Doubt doubt) {
      return unchanged;
    }
  }

  private static String replaceBodies(String text, List<Body> bodies, Set<String> stubKeys) {
    StringBuilder out = new StringBuilder(text.length());
    int last = 0;
    for (Body body : bodies) {
      if (stubKeys.contains(body.key())) {
        out.append(text, last, body.start()).append("{}");
        last = body.end();
      }
    }
    return out.append(text, last, text.length()).toString();
  }

  /** Every method/constructor body at type-body depth, in source order, with its member key. */
  private static List<Body> scan(String text) {
    List<Body> bodies = new ArrayList<>();
    Map<String, Integer> occurrences = new HashMap<>();
    // One frame per open brace: the header of a type body, or null for any other block.
    List<String> stack = new ArrayList<>();
    StringBuilder header = new StringBuilder();
    int i = 0;
    while (i < text.length()) {
      int end = skipCommentOrLiteral(text, i);
      if (end >= 0) {
        char first = text.charAt(i);
        header.append(first == '/' ? " " : first == '\'' ? "''" : "\"\"");
        i = end;
        continue;
      }
      char c = text.charAt(i++);
      if (c == ';') {
        header.setLength(0);
      } else if (c == '}') {
        if (stack.isEmpty()) {
          throw new Doubt();
        }
        stack.remove(stack.size() - 1);
        header.setLength(0);
      } else if (c == '{') {
        String head = normalise(header);
        header.setLength(0);
        String top = stack.isEmpty() ? null : stack.get(stack.size() - 1);
        boolean typeLevel = stack.isEmpty() || top != null;
        if (typeLevel && isTypeHeader(head)) {
          stack.add(head);
          continue;
        }
        if (typeLevel && !stack.isEmpty() && isMethodHeader(head, top)) {
          int close = matchingBrace(text, i - 1);
          String key = String.join("\u0001", stack) + "\u0002" + head;
          int occurrence = occurrences.merge(key, 1, Integer::sum);
          bodies.add(new Body(key + "\u0002" + occurrence, i - 1, close + 1));
          i = close + 1;
          continue;
        }
        stack.add(null);
      } else {
        header.append(c);
      }
    }
    if (!stack.isEmpty()) {
      throw new Doubt();
    }
    return bodies;
  }

  /** Index just past a comment or literal starting at {@code i}, or -1 if none starts there. */
  private static int skipCommentOrLiteral(String text, int i) {
    if (text.startsWith("//", i)) {
      int newline = text.indexOf('\n', i);
      return newline < 0 ? text.length() : newline;
    }
    if (text.startsWith("/*", i)) {
      int close = text.indexOf("*/", i + 2);
      if (close < 0) {
        throw new Doubt();
      }
      return close + 2;
    }
    if (text.startsWith("\"\"\"", i)) {
      int j = i + 3;
      while (true) {
        if (j >= text.length()) {
          throw new Doubt();
        }
        if (text.charAt(j) == '\\') {
          j += 2;
        } else if (text.startsWith("\"\"\"", j)) {
          return j + 3;
        } else {
          j++;
        }
      }
    }
    char quote = text.charAt(i);
    if (quote == '"' || quote == '\'') {
      int j = i + 1;
      while (true) {
        if (j >= text.length() || text.charAt(j) == '\n') {
          throw new Doubt();
        }
        char c = text.charAt(j);
        if (c == '\\') {
          j += 2;
        } else if (c == quote) {
          return j + 1;
        } else {
          j++;
        }
      }
    }
    return -1;
  }

  /** Index of the brace closing the one at {@code open}. */
  private static int matchingBrace(String text, int open) {
    int depth = 0;
    int j = open;
    while (j < text.length()) {
      int end = skipCommentOrLiteral(text, j);
      if (end >= 0) {
        j = end;
        continue;
      }
      char c = text.charAt(j++);
      if (c == '{') {
        depth++;
      } else if (c == '}' && --depth == 0) {
        return j - 1;
      }
    }
    throw new Doubt();
  }

  /** Header text since the last boundary, with annotations removed and whitespace collapsed. */
  private static String normalise(CharSequence header) {
    return ANNOTATION.matcher(header).replaceAll(" ").replaceAll("\\s+", " ").trim();
  }

  private static boolean isTypeHeader(String head) {
    return TYPE_HEADER.matcher(head).find() && !hasTopLevelEquals(head) && !NEW_TOKEN.matcher(head).find();
  }

  /**
   * A method or constructor: a parameter list at the end of the header (optionally followed by
   * {@code throws}), an identifier right before the first {@code (}, no {@code =} outside the
   * parentheses and no {@code new}. Inside an enum body, a bare identifier before {@code (} is an
   * enum constant with a class body, not a method.
   */
  private static boolean isMethodHeader(String head, String enclosingHeader) {
    int open = head.indexOf('(');
    if (open < 0
        || hasTopLevelEquals(head)
        || NEW_TOKEN.matcher(head).find()
        || !METHOD_TAIL.matcher(head).find()) {
      return false;
    }
    String prefix = head.substring(0, open);
    if (!NAME_AT_END.matcher(prefix.trim()).find()) {
      return false;
    }
    boolean enumConstant =
        ENUM_HEADER.matcher(enclosingHeader).find()
            && ENUM_CONSTANT_PREFIX.matcher(prefix).matches();
    return !enumConstant;
  }

  private static boolean hasTopLevelEquals(String head) {
    int depth = 0;
    for (int k = 0; k < head.length(); k++) {
      char c = head.charAt(k);
      if (c == '(') {
        depth++;
      } else if (c == ')') {
        depth--;
      } else if (c == '=' && depth == 0) {
        return true;
      }
    }
    return false;
  }
}

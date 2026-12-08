package chc.conceptual;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.comments.Comment;
import com.github.javaparser.ast.comments.JavadocComment;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Extracts conceptual terms from a Java class: identifiers split on camelCase boundaries and
 * Javadoc/block comment words. Stopwords are removed. Returns a term frequency map per class FQN.
 */
public final class TermExtractor {

  private static final String GIT_DIR_SEGMENT =
      java.io.File.separator + ".git" + java.io.File.separator;

  private static final Set<String> STOPWORDS =
      Set.of(
          "a", "an", "the", "is", "are", "was", "were", "be", "been", "being",
          "have", "has", "had", "does", "did", "will", "would", "could",
          "should", "may", "might", "shall", "can", "need", "dare", "ought",
          "used", "to", "of", "in", "for", "on", "with", "at", "by", "from",
          "as", "into", "through", "during", "before", "after", "above", "below",
          "between", "out", "off", "over", "under", "again", "further", "then",
          "once", "here", "there", "when", "where", "why", "how", "all", "both",
          "each", "few", "more", "most", "other", "some", "such", "no", "nor",
          "not", "only", "own", "same", "so", "than", "too", "very", "just",
          "don", "now", "get", "set", "add", "remove", "this", "that", "these",
          "those", "it", "its", "i", "me", "my", "we", "our", "you", "your",
          "he", "him", "his", "she", "her", "they", "them", "their", "what",
          "which", "who", "whom", "class", "interface", "enum", "extends",
          "implements", "package", "import", "public", "private", "protected",
          "static", "final", "abstract", "void", "return", "new", "null",
          "true", "false", "if", "else", "switch", "case", "default", "break",
          "continue", "while", "do", "try", "catch", "finally", "throw",
          "throws", "synchronized", "volatile", "transient", "native", "strictfp");

  private static final ThreadLocal<JavaParser> PARSER =
      ThreadLocal.withInitial(
          () -> {
            ParserConfiguration configuration = new ParserConfiguration();
            configuration.setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
            return new JavaParser(configuration);
          });

  private TermExtractor() {}

  /** Returns a map from class FQN to its term frequency map (term → count). */
  public static Map<String, Map<String, Integer>> extractAll(Path projectRoot) {
    Map<String, Map<String, Integer>> result = new LinkedHashMap<>();
    for (Path file : javaFilesUnder(projectRoot)) {
      extractFromFile(file).forEach(result::putIfAbsent);
    }
    return result;
  }

  /**
   * Same as {@link #extractAll(Path)} over units the caller already parsed (with comments
   * attributed — the default), in the caller's order, so the graph build doesn't re-read and
   * re-parse every file a second time just for CoCC.
   */
  public static Map<String, Map<String, Integer>> extractAll(Collection<CompilationUnit> units) {
    // Units are independent (read-only ASTs, no shared state), so extract in parallel and merge
    // sequentially in the caller's order: putIfAbsent keeps the first unit's entry exactly as
    // the old single-threaded loop did.
    List<Map<String, Map<String, Integer>>> perUnit =
        units.parallelStream().map(TermExtractor::extractFromUnit).toList();
    Map<String, Map<String, Integer>> result = new LinkedHashMap<>();
    for (Map<String, Map<String, Integer>> terms : perUnit) {
      terms.forEach(result::putIfAbsent);
    }
    return result;
  }

  /** Extracts term frequencies from a single .java file. */
  public static Map<String, Map<String, Integer>> extractFromFile(Path file) {
    try {
      byte[] bytes = Files.readAllBytes(file);
      ParseResult<CompilationUnit> parseResult =
          PARSER.get().parse(new String(bytes, StandardCharsets.UTF_8));
      if (parseResult.getResult().isEmpty()) {
        return new LinkedHashMap<>();
      }
      return extractFromUnit(parseResult.getResult().get());
    } catch (Exception e) {
      System.err.println("Skipping unreadable file " + file + ": " + e.getMessage());
      return new LinkedHashMap<>();
    }
  }

  private static Map<String, Map<String, Integer>> extractFromUnit(CompilationUnit cu) {
    Map<String, Map<String, Integer>> result = new LinkedHashMap<>();
    String packagePrefix =
        cu.getPackageDeclaration().map(pd -> pd.getNameAsString() + ".").orElse("");

    for (ClassOrInterfaceDeclaration cid : cu.findAll(ClassOrInterfaceDeclaration.class)) {
      processType(cid, packagePrefix, result);
    }
    for (EnumDeclaration ed : cu.findAll(EnumDeclaration.class)) {
      processEnum(ed, packagePrefix, result);
    }
    for (RecordDeclaration rd : cu.findAll(RecordDeclaration.class)) {
      processRecord(rd, packagePrefix, result);
    }
    return result;
  }

  private static void processType(
      ClassOrInterfaceDeclaration cid,
      String packagePrefix,
      Map<String, Map<String, Integer>> result) {
    String fqn = packagePrefix + cid.getNameAsString();
    Map<String, Integer> terms = new LinkedHashMap<>();
    collectTermsFromIdentifiers(cid, terms);
    collectTermsFromComments(cid, terms);
    result.put(fqn, terms);
  }

  private static void processEnum(
      EnumDeclaration ed,
      String packagePrefix,
      Map<String, Map<String, Integer>> result) {
    String fqn = packagePrefix + ed.getNameAsString();
    Map<String, Integer> terms = new LinkedHashMap<>();
    collectTermsFromIdentifiers(ed, terms);
    collectTermsFromComments(ed, terms);
    result.put(fqn, terms);
  }

  private static void processRecord(
      RecordDeclaration rd,
      String packagePrefix,
      Map<String, Map<String, Integer>> result) {
    String fqn = packagePrefix + rd.getNameAsString();
    Map<String, Integer> terms = new LinkedHashMap<>();
    collectTermsFromIdentifiers(rd, terms);
    collectTermsFromComments(rd, terms);
    result.put(fqn, terms);
  }

  private static void collectTermsFromIdentifiers(
      BodyDeclaration<?> node, Map<String, Integer> terms) {
    node.findAll(com.github.javaparser.ast.Node.class)
        .forEach(
            n -> {
              // Extract names from any node that has a getName method
              try {
                var getNameMethod = n.getClass().getMethod("getName");
                Object nameObj = getNameMethod.invoke(n);
                if (nameObj instanceof com.github.javaparser.ast.Node nameNode) {
                  addTerms(splitCamelCase(nameNode.toString()), terms);
                }
              } catch (Exception ignored) {
                // Not all nodes have getName
              }
            });
  }

  private static void collectTermsFromComments(
      BodyDeclaration<?> node, Map<String, Integer> terms) {
    node.findAll(Comment.class)
        .forEach(
            comment -> {
              String text = comment.getContent();
              if (comment instanceof JavadocComment) {
                text = stripJavadoc(text);
              }
              addTerms(extractWords(text), terms);
            });
  }

  /** Splits a camelCase or snake_case identifier into lowercase word tokens. */
  static Set<String> splitCamelCase(String identifier) {
    Set<String> tokens = new LinkedHashSet<>();
    String normalized = identifier.replaceAll("[_\\-]+", " ");
    String spaced = normalized.replaceAll("([a-z0-9])([A-Z])", "$1 $2");
    spaced = spaced.replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2");
    for (String token : spaced.toLowerCase(Locale.ROOT).split("\\s+")) {
      String clean = token.replaceAll("[^a-z0-9]", "");
      if (clean.length() >= 2 && !STOPWORDS.contains(clean)) {
        tokens.add(clean);
      }
    }
    return tokens;
  }

  /** Extracts lowercase word tokens from free-form text (comments, Javadoc). */
  static Set<String> extractWords(String text) {
    Set<String> tokens = new LinkedHashSet<>();
    if (text == null || text.isBlank()) {
      return tokens;
    }
    String stripped = text.replaceAll("<[^>]+>", " ");
    for (String token : stripped.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
      if (token.length() >= 2 && !STOPWORDS.contains(token)) {
        tokens.add(token);
      }
    }
    return tokens;
  }

  private static String stripJavadoc(String content) {
    return content.replaceAll("\\s*\\*\\s*", " ").trim();
  }

  private static void addTerms(Set<String> newTerms, Map<String, Integer> terms) {
    for (String term : newTerms) {
      terms.merge(term, 1, Integer::sum);
    }
  }

  private static List<Path> javaFilesUnder(Path root) {
    try (Stream<Path> walk = Files.walk(root)) {
      return walk.filter(p -> !p.toString().contains(GIT_DIR_SEGMENT))
          .filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          .filter(p -> p.toString().endsWith(".java"))
          .toList();
    } catch (Exception e) {
      return List.of();
    }
  }
}

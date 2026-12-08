package chc.changes;

import chc.changes.DispatchResolver.Side;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.PathFilter;

/**
 * Run-wide, blob-keyed cache of the little {@link DispatchResolver} needs to know about each
 * {@code .java} file: every class's FQN, whether it is concrete, the name written in its {@code
 * extends} clause, and its method signatures (virtual? has a body?). A {@link Side} for any
 * commit's tree is assembled from these facts; only blobs never seen before get parsed.
 *
 * <p>This replaces writing the whole tree to a scratch directory and re-parsing every file with
 * a fresh symbol solver for each dispatch-relevant commit. On a whole-repo analysis that meant
 * (commits × files) parses and one full AST forest per commit, which ran out of memory on Netty.
 * Facts are plain strings and booleans, so the index for a repo's entire history fits comfortably
 * in memory. Safe for concurrent use
 * from {@code RepoScorer}'s worker pool: a race on the same unseen blob parses it twice and keeps
 * one copy, never a wrong one.
 */
public final class TypeHierarchyIndex {

  /** One method: virtually dispatchable (non-private, non-static instance method) and has a body. */
  public record MethodFacts(boolean virtual, boolean hasBody) {}

  /**
   * One class or interface. {@code extendsName} is the superclass exactly as written (may be
   * simple, qualified, or nested), {@code null} when absent; {@link Side#of} resolves it.
   */
  public record TypeFacts(String fqn, boolean concrete, String extendsName, Map<MethodSignature, MethodFacts> methods) {
    public TypeFacts {
      // Insertion-ordered, not Map.copyOf (per-JVM randomized iteration order; see ClassSnapshot).
      methods = Collections.unmodifiableMap(new LinkedHashMap<>(methods));
    }
  }

  /**
   * One compilation unit. {@code imports} keep the trailing {@code .*} for on-demand imports.
   * {@code topLevelFqns} (every top-level type, of any kind) and {@code nestedTypeCount} (every
   * other type declaration, local classes included) are what {@code chc.history.EntityExtractor}
   * derives per changed blob — carried here so history and dispatch share one parse per blob.
   */
  public record FileFacts(
      String packageName,
      List<String> imports,
      List<TypeFacts> types,
      Set<String> topLevelFqns,
      int nestedTypeCount) {
    public FileFacts {
      imports = List.copyOf(imports);
      types = List.copyOf(types);
      // Insertion order matters: Transaction.entities() is built from this in declaration order.
      topLevelFqns = Collections.unmodifiableSet(new LinkedHashSet<>(topLevelFqns));
    }
  }

  private static final FileFacts EMPTY = new FileFacts("", List.of(), List.of(), Set.of(), 0);

  // No symbol solver, no tokens, no comments — facts only need the AST shape.
  private static final ThreadLocal<JavaParser> PARSER =
      ThreadLocal.withInitial(
          () -> {
            ParserConfiguration configuration = new ParserConfiguration();
            // Validator pass removed, JAVA_21 kept (yield lexing); see ParserSupport.
            ParserSupport.withoutValidation(configuration);
            configuration.setStoreTokens(false);
            configuration.setAttributeComments(false);
            return new JavaParser(configuration);
          });

  private final ConcurrentMap<ObjectId, FileFacts> byBlob = new ConcurrentHashMap<>();

  /** Number of distinct blobs parsed so far — the whole point of the index, and what tests check. */
  public int parsedBlobCount() {
    return byBlob.size();
  }

  /** Facts for every {@code .java} blob under {@code scopePath} (empty = whole tree) in {@code tree}. */
  Side sideOf(Repository repository, RevTree tree, String scopePath) throws IOException {
    List<FileFacts> files = new ArrayList<>();
    try (TreeWalk treeWalk = new TreeWalk(repository)) {
      treeWalk.addTree(tree);
      treeWalk.setRecursive(true);
      if (!scopePath.isEmpty()) {
        treeWalk.setFilter(PathFilter.create(scopePath));
      }
      while (treeWalk.next()) {
        String path = treeWalk.getPathString();
        if (!path.endsWith(".java")) {
          continue;
        }
        files.add(factsFor(treeWalk.getObjectReader(), treeWalk.getObjectId(0), path));
      }
    }
    return Side.of(files);
  }

  /** Facts for one blob, parsed on first sight only. {@code path} is for diagnostics. */
  public FileFacts factsFor(ObjectReader reader, ObjectId blobId, String path) throws IOException {
    FileFacts cached = byBlob.get(blobId);
    if (cached != null) {
      return cached;
    }
    FileFacts parsed = parse(path, reader.open(blobId).getBytes());
    FileFacts winner = byBlob.putIfAbsent(blobId, parsed);
    return winner == null ? parsed : winner;
  }

  /** Empty facts (rather than throwing) if the revision does not parse. */
  public static FileFacts parse(String path, byte[] source) {
    ParseResult<CompilationUnit> result =
        PARSER.get().parse(new String(source, StandardCharsets.UTF_8));
    if (result.getResult().isEmpty()) {
      System.err.println("Skipping unparsable revision of " + path + ": " + result.getProblems());
      return EMPTY;
    }
    CompilationUnit cu = result.getResult().get();
    String packageName = cu.getPackageDeclaration().map(pd -> pd.getNameAsString()).orElse("");
    List<String> imports = new ArrayList<>();
    for (ImportDeclaration imp : cu.getImports()) {
      if (imp.isStatic()) {
        continue;
      }
      imports.add(imp.isAsterisk() ? imp.getNameAsString() + ".*" : imp.getNameAsString());
    }
    List<TypeFacts> types = new ArrayList<>();
    Set<String> topLevelFqns = new LinkedHashSet<>();
    String prefix = packageName.isEmpty() ? "" : packageName + ".";
    for (TypeDeclaration<?> type : cu.getTypes()) {
      topLevelFqns.add(prefix + type.getNameAsString());
      visit(type, prefix + type.getNameAsString(), types);
    }
    // findAll also sees local classes inside method bodies, which the member walk in visit()
    // (rightly) skips — EntityExtractor has always counted them, so keep counting them.
    int nestedTypeCount = cu.findAll(TypeDeclaration.class).size() - cu.getTypes().size();
    return new FileFacts(packageName, imports, types, topLevelFqns, nestedTypeCount);
  }

  // Same FQN scheme as ClassSnapshotExtractor (pkg.Outer.Inner) and the same member walk, so
  // the signatures here line up with the ClassSnapshots MemberDiffer produced for the seeds.
  private static void visit(TypeDeclaration<?> type, String fqn, List<TypeFacts> out) {
    if (type instanceof ClassOrInterfaceDeclaration decl) {
      Map<MethodSignature, MethodFacts> methods = new LinkedHashMap<>();
      for (BodyDeclaration<?> member : type.getMembers()) {
        if (member instanceof MethodDeclaration method) {
          methods.put(
              ClassSnapshotExtractor.signatureOf(method),
              new MethodFacts(isVirtual(method), method.getBody().isPresent()));
        }
      }
      boolean concrete =
          !decl.isInterface()
              && decl.getModifiers().stream()
                  .noneMatch(m -> m.getKeyword() == Modifier.Keyword.ABSTRACT);
      String extendsName =
          decl.getExtendedTypes().isEmpty()
              ? null
              : decl.getExtendedTypes().get(0).getNameWithScope();
      out.add(new TypeFacts(fqn, concrete, extendsName, methods));
    }
    for (BodyDeclaration<?> member : type.getMembers()) {
      if (member instanceof TypeDeclaration<?> nested) {
        visit(nested, fqn + "." + nested.getNameAsString(), out);
      }
    }
  }

  private static boolean isVirtual(CallableDeclaration<?> callable) {
    for (Modifier modifier : callable.getModifiers()) {
      if (modifier.getKeyword() == Modifier.Keyword.PRIVATE
          || modifier.getKeyword() == Modifier.Keyword.STATIC) {
        return false;
      }
    }
    return true;
  }
}
